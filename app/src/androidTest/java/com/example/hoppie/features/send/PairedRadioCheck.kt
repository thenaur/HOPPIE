package com.example.hoppie.features.send

import android.net.Uri
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.example.hoppie.HoppieApplication
import com.example.hoppie.data.nearby.*
import com.example.hoppie.features.receive.ReceiveViewModel
import com.example.hoppie.features.transfers.CompletedTransferHistory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PairedRadioCheck {
    @Test fun exchange() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val peer = requireNotNull(args.getString("peer"))
        val send = args.getString("direction") == "send"
        val app = inst.targetContext.applicationContext as HoppieApplication
        val session = app.nearby
        val history = CompletedTransferHistory(app)
        val before = history.load().size
        val sender = SendViewModel(app)
        val receiver = ReceiveViewModel { transfer, name -> history.record(transfer, true, name) }
        val files = List(2) { File.createTempFile("hoppie-radio-", ".txt", app.cacheDir).apply { writeText(name) } }
        val gate = File(app.cacheDir, "paired-lifecycle-code")
        try {
            gate.delete()
            withTimeout(90000) {
                if (send) {
                    withContext(Dispatchers.Main) { sender.addFiles(files.map(Uri::fromFile)) }
                    sender.state.first { it.files.size == 2 }
                }
                withContext(Dispatchers.Main) {
                    session.start(if (send) NearbyRole.Advertiser else NearbyRole.Discoverer)
                }
                if (!send) {
                    val found = session.state.first { it.endpoints.values.any { p -> p.name == peer } }
                    withContext(Dispatchers.Main) { session.request(found.endpoints.values.first { it.name == peer }.id) }
                }
                val prompt = session.state.first { it.phase == Phase.Verify }
                assertEquals(peer, prompt.peer?.name)
                Log.i("HoppieTabCheck", "VERIFY " + prompt.digits)
                while (!gate.exists() || gate.readText().trim() != prompt.digits) delay(75)
                withContext(Dispatchers.Main) { session.decide(prompt, true) }
                val connected = session.state.first { it.phase == Phase.Connected }
                val link = app.transport.link.filterNotNull().first()
                if (send) {
                    withContext(Dispatchers.Main) {
                        sender.offerConnectedFiles(connected.generation, connected.peer!!.id, peer, link::sender)
                    }
                    sender.state.first { it.transfer?.status == TransferStatus.Completed }
                } else {
                    val offer = link.incoming.filterNotNull().first()
                    withContext(Dispatchers.Main) {
                        assertTrue(receiver.onIncomingFileOffer(offer, link))
                        receiver.acceptFiles()
                    }
                    receiver.state.first { it.transfer?.status == TransferStatus.Completed }
                }
                session.state.first { it.phase == Phase.Idle }
                val records = history.load()
                assertEquals(before + 1, records.size)
                assertEquals(!send, records.first().received)
                assertEquals(peer, records.first().peerName)
                assertEquals(2, records.first().files.size)
            }
        } finally {
            withContext(Dispatchers.Main) { session.stop() }
            files.forEach { it.delete() }
            gate.delete()
        }
        Unit
    }
}
