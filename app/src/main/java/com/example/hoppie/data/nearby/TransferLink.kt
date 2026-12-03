package com.example.hoppie.data.nearby

import com.example.hoppie.features.receive.IncomingFileOffer
import com.example.hoppie.features.receive.IncomingFilesActions
import com.example.hoppie.features.send.OutgoingFilesActions
import com.example.hoppie.features.send.SelectedFile
import kotlinx.coroutines.flow.StateFlow

internal interface TransferLink : IncomingFilesActions {
    val incoming: StateFlow<IncomingFileOffer?>
    suspend fun rejectBusy(offer: IncomingFileOffer)
    fun sender(selected: List<SelectedFile>): OutgoingFilesActions
}
