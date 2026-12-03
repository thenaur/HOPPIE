package com.example.hoppie.data.nearby

import android.content.Context
import com.example.hoppie.core.components.FileOfferDecision
import com.example.hoppie.core.components.OfferedFile
import com.example.hoppie.features.receive.IncomingFileOffer
import com.example.hoppie.features.receive.asTransferFile
import com.example.hoppie.features.send.FileTransferEvent
import com.example.hoppie.features.send.OutgoingFilesActions
import com.example.hoppie.features.send.SelectedFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private class WifiPeerCancelledException : IOException("Transfer cancelled")

internal class WifiDirectLink(
    private val app: Context,
    private val peer: Peer,
    private val role: NearbyRole,
    private val sendPacket: suspend (Byte, ByteArray, Int) -> Unit,
    private val finishSession: () -> Unit,
    private val authenticated: () -> Boolean
) : TransferLink {
    private val store = ReceivedPdfStore(app)
    private val pending = MutableStateFlow<IncomingFileOffer?>(null)
    override val incoming = pending.asStateFlow()
    private val linkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var active: BatchAttempt? = null
    @Volatile private var receiving: ReceivingFile? = null
    private val receivedFiles = ConcurrentHashMap<String, CompletableDeferred<File>>()
    private val tempFilesToCleanup = ConcurrentHashMap<String, File>()
    val finalReceipt = FinalReceipt()

    private class ReceivingFile(
        val item: FileExchange,
        val tempFile: File,
        val output: FileOutputStream,
        var bytesWritten: Long = 0L
    )

    private suspend fun control(frame: TransferFrame) {
        if (!authenticated()) throw IOException("Peer disconnected")
        val encoded = frame.encode()
        sendPacket(WifiDirectWire.PACKET_CONTROL, encoded, encoded.size)
    }

    override fun sender(selected: List<SelectedFile>): OutgoingFilesActions = object : OutgoingFilesActions {
        override suspend fun offerFiles(endpointId: String, manifest: List<OfferedFile>): FileOfferDecision {
            check(role == NearbyRole.Advertiser && authenticated() && endpointId == peer.id && active == null)
            require(manifest.size == selected.size && manifest.size in 1..TransferFrame.MAX_FILES)
            val entries = manifest.mapIndexed { index, file -> ManifestEntry(file, index.toLong()) }
            val legacy = manifest.singleOrNull()?.name?.endsWith(".pdf", true) == true
            val tx = BatchAttempt(TransferFrame(UUID.randomUUID(), PdfCommand.OFFER, legacy, entries))
            active = tx
            try {
                control(tx.offer)
                val answer = tx.decision.waitFor(300_000)
                if (tx.approved.isEmpty()) release(tx)
                return answer
            } catch (error: Exception) {
                abort(tx, notify = true)
                throw error
            }
        }

        override fun transfer(endpointId: String, files: Map<String, SelectedFile>) = flow {
            val tx = checkNotNull(active)
            var cancelledByPeer = false
            try {
                check(endpointId == peer.id && tx.approved.isNotEmpty())
                check(tx.approved.map { it.entry.file.id }.toSet() == files.keys)
                val buffer = ByteArray(WifiDirectWire.CHUNK_BYTES)
                for (item in tx.approved) {
                    val id = item.entry.file.id
                    val selectedFile = files.getValue(id)
                    val uri = selectedFile.uri
                    item.started.complete(Unit)
                    control(tx.reply(PdfCommand.START, listOf(id)))
                    val header = FileHeaderPayload(id, item.entry.file.sizeBytes).encode()
                    sendPacket(WifiDirectWire.PACKET_FILE_HEADER, header, header.size)

                    val stream = app.contentResolver.openInputStream(uri)
                        ?: throw IOException("Could not open selected file")
                    var totalSent = 0L
                    stream.use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (active !== tx || !authenticated()) throw IOException("Transfer aborted")
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read > 0) {
                                sendPacket(WifiDirectWire.PACKET_FILE_CHUNK, buffer, read)
                                totalSent += read
                                emit(FileTransferEvent.BytesSent(uri, totalSent))
                            }
                        }
                    }
                    check(totalSent == item.entry.file.sizeBytes) {
                        "Unexpected file size: sent=$totalSent expected=${item.entry.file.sizeBytes}"
                    }

                    val eof = FileIdPayload.encode(id)
                    sendPacket(WifiDirectWire.PACKET_FILE_EOF, eof, eof.size)
                    emit(FileTransferEvent.Verifying(uri))
                    item.saved.waitFor(90_000)
                    emit(FileTransferEvent.Verified(uri))
                }
                release(tx)
            } catch (_: WifiPeerCancelledException) {
                cancelledByPeer = true
                emit(FileTransferEvent.Cancelled)
            } finally {
                abort(tx, notify = !cancelledByPeer)
            }
        }.flowOn(Dispatchers.IO)

        override fun finishSession() {
            if (active == null && authenticated()) {
                linkScope.launch {
                    runCatching { sendPacket(WifiDirectWire.PACKET_BYE, ByteArray(0), 0) }
                }.invokeOnCompletion {
                    this@WifiDirectLink.finishSession()
                }
            }
        }

        override suspend fun cancelTransfer(endpointId: String) = cancel()
    }

    override suspend fun inspectDestination(offer: IncomingFileOffer) = store.inspect(offer.files)

    private fun incomingAttempt(offer: IncomingFileOffer): BatchAttempt = checkNotNull(active).also {
        check(role == NearbyRole.Discoverer && it.offer.transfer.toString() == offer.sessionId)
    }

    override suspend fun rejectBusy(offer: IncomingFileOffer) {
        val tx = incomingAttempt(offer)
        try {
            decline(offer)
        } catch (error: Exception) {
            abort(tx, notify = true)
            if (error is CancellationException) throw error
        }
    }

    override suspend fun decline(offer: IncomingFileOffer) {
        val tx = incomingAttempt(offer)
        finalReceipt.sending()
        try {
            control(tx.reply(PdfCommand.DECLINE))
            release(tx)
            finalReceipt.finish(delivered = true)
        } catch (error: Exception) {
            finalReceipt.finish(delivered = false)
            throw error
        }
    }

    override suspend fun accept(offer: IncomingFileOffer, destinations: Map<String, String>): Flow<FileTransferEvent> {
        val tx = incomingAttempt(offer)
        if (destinations.isEmpty()) {
            finalReceipt.sending()
            try {
                control(tx.reply(PdfCommand.SKIP))
                release(tx)
                finalReceipt.finish(delivered = true)
            } catch (error: Exception) {
                finalReceipt.finish(delivered = false)
                throw error
            }
            return emptyFlow()
        }
        try {
            tx.approve(destinations.keys)
            tx.approved.forEach { item ->
                receivedFiles[item.entry.file.id] = CompletableDeferred()
            }
            control(tx.reply(PdfCommand.ACCEPT, destinations.keys.toList()))
            tx.approved.first().started.waitFor(30_000)
        } catch (error: Exception) {
            abort(tx, notify = true)
            throw error
        }
        return flow {
            var cancelledByPeer = false
            try {
                for (item in tx.approved) {
                    val file = item.entry.file
                    val uri = file.asTransferFile().uri
                    item.started.waitFor(30_000)
                    item.byteUpdates().collect { emit(FileTransferEvent.BytesSent(uri, it)) }
                    emit(FileTransferEvent.Verifying(uri))
                    val tempFile = checkNotNull(receivedFiles[file.id]).waitFor(30_000)
                    val saved = try {
                        store.save(file, destinations.getValue(file.id), { active === tx && authenticated() }) {
                            tempFile.inputStream()
                        }
                    } finally {
                        tempFile.delete()
                    }
                    emit(FileTransferEvent.Verified(uri, saved))
                    item.saved.complete(Unit)
                    if (item === tx.approved.last()) finalReceipt.sending()
                    control(tx.reply(PdfCommand.SAVED, listOf(file.id)))
                }
                release(tx)
                finalReceipt.finish(delivered = true)
            } catch (_: WifiPeerCancelledException) {
                cancelledByPeer = true
                emit(FileTransferEvent.Cancelled)
            } finally {
                abort(tx, notify = !cancelledByPeer)
                finalReceipt.finish(delivered = cancelledByPeer)
            }
        }
    }

    override suspend fun cancelTransfer(offer: IncomingFileOffer): Boolean {
        incomingAttempt(offer)
        return cancel()
    }

    private suspend fun cancel(): Boolean {
        val tx = active ?: return false
        finalReceipt.sending()
        try {
            control(tx.reply(PdfCommand.CANCEL))
            finalReceipt.finish(delivered = true)
        } catch (error: Exception) {
            finalReceipt.finish(delivered = false)
            throw error
        } finally {
            abort(tx, notify = false)
        }
        return true
    }

    fun onPacketReceived(type: Byte, payload: ByteArray) {
        if (!authenticated()) return
        try {
            when (type) {
                WifiDirectWire.PACKET_CONTROL -> handleControl(TransferFrame.decode(payload))
                WifiDirectWire.PACKET_FILE_HEADER -> handleFileHeader(FileHeaderPayload.decode(payload))
                WifiDirectWire.PACKET_FILE_CHUNK -> handleFileChunk(payload)
                WifiDirectWire.PACKET_FILE_EOF -> handleFileEof(FileIdPayload.decode(payload))
                WifiDirectWire.PACKET_BYE -> {
                    if (active == null) finishSession()
                }
                else -> error("Unexpected packet type: $type")
            }
        } catch (_: Exception) {
            active?.let { abort(it, notify = true) }
        }
    }

    private fun handleControl(frame: TransferFrame) {
        if (frame.command == PdfCommand.OFFER) {
            check(role == NearbyRole.Discoverer && active == null)
            finalReceipt.reset()
            active = BatchAttempt(frame)
            pending.value = IncomingFileOffer(frame.transfer.toString(), peer.name, frame.entries.map { it.file })
            return
        }
        val tx = active ?: return
        if (tx.offer.transfer != frame.transfer || tx.offer.legacy != frame.legacy) return
        when (frame.command) {
            PdfCommand.ACCEPT, PdfCommand.DECLINE, PdfCommand.SKIP -> {
                check(role == NearbyRole.Advertiser && !tx.decision.isCompleted)
                tx.decision.complete(when (frame.command) {
                    PdfCommand.DECLINE -> FileOfferDecision.Declined
                    PdfCommand.SKIP -> FileOfferDecision.Accepted(emptySet())
                    else -> {
                        val ids = if (frame.legacy) listOf(tx.items.single().entry.file.id) else frame.ids
                        tx.approve(ids)
                        FileOfferDecision.Accepted(ids.toSet())
                    }
                })
            }
            PdfCommand.START -> {
                val item = tx.resolve(frame)
                check(role == NearbyRole.Discoverer && item === tx.approved.first { !it.saved.isCompleted })
                check(item.started.complete(Unit))
            }
            PdfCommand.SAVED -> {
                val item = tx.resolve(frame)
                check(role == NearbyRole.Advertiser && item.started.isCompleted)
                check(item.saved.complete(Unit))
            }
            PdfCommand.CANCEL -> cancelFromPeer(tx)
            PdfCommand.FAIL -> abort(tx, notify = false)
            PdfCommand.OFFER -> error("Already handled")
        }
    }

    private fun handleFileHeader(header: FileHeaderPayload) {
        val tx = checkNotNull(active)
        check(role == NearbyRole.Discoverer && receiving == null)
        val item = tx.approved.first { it.entry.file.id == header.fileId && !it.saved.isCompleted }
        check(header.sizeBytes == item.entry.file.sizeBytes)
        val tempFile = File.createTempFile("hoppie_rx_", ".tmp", app.cacheDir)
        receiving = ReceivingFile(item, tempFile, FileOutputStream(tempFile))
    }

    private fun handleFileChunk(bytes: ByteArray) {
        val current = checkNotNull(receiving)
        check(role == NearbyRole.Discoverer)
        current.bytesWritten += bytes.size
        check(current.bytesWritten <= current.item.entry.file.sizeBytes)
        if (bytes.isNotEmpty()) current.output.write(bytes)
        current.item.progress.trySend(current.bytesWritten)
    }

    private fun handleFileEof(fileId: String) {
        val current = checkNotNull(receiving)
        check(current.item.entry.file.id == fileId)
        check(current.bytesWritten == current.item.entry.file.sizeBytes)
        receiving = null
        current.output.flush()
        current.output.close()
        current.item.progress.close()
        tempFilesToCleanup[fileId] = current.tempFile
        receivedFiles[fileId]?.complete(current.tempFile) ?: current.tempFile.delete()
    }

    private fun cleanupReceiving() {
        receiving?.let { current ->
            receiving = null
            runCatching { current.output.close() }
            current.tempFile.delete()
        }
        tempFilesToCleanup.values.forEach { file ->
            runCatching { file.delete() }
        }
        tempFilesToCleanup.clear()
        receivedFiles.clear()
    }

    private fun release(tx: BatchAttempt) {
        if (active !== tx) return
        active = null
        pending.value = null
        cleanupReceiving()
    }

    private fun abort(tx: BatchAttempt, notify: Boolean) {
        if (active !== tx) return
        if (notify && authenticated()) {
            linkScope.launch {
                runCatching {
                    val encoded = tx.reply(PdfCommand.FAIL).encode()
                    sendPacket(WifiDirectWire.PACKET_CONTROL, encoded, encoded.size)
                }
            }
        }
        val error = IOException("File exchange ended")
        receivedFiles.values.forEach { it.completeExceptionally(error) }
        release(tx)
        tx.decision.completeExceptionally(error)
        tx.items.forEach { it.end(error) }
    }

    private fun cancelFromPeer(tx: BatchAttempt) {
        if (active !== tx) return
        finalReceipt.sending()
        finalReceipt.finish(delivered = true)
        val error = WifiPeerCancelledException()
        receivedFiles.values.forEach { it.completeExceptionally(error) }
        release(tx)
        tx.decision.completeExceptionally(error)
        tx.items.forEach { it.end(error) }
    }

    fun close() {
        active?.let { abort(it, notify = false) }
        cleanupReceiving()
        linkScope.cancel()
    }
}

private suspend fun <T : Any> CompletableDeferred<T>.waitFor(ms: Long): T =
    withTimeoutOrNull(ms) { await() } ?: throw IOException("Peer did not respond")
