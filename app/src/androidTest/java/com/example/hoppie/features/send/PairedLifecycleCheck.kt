package com.example.hoppie.features.send

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.hoppie.HoppieApplication
import com.example.hoppie.MainActivity
import com.example.hoppie.data.nearby.Phase
import com.example.hoppie.features.transfers.CompletedTransferHistory
import com.example.hoppie.features.transfers.summaryLine
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PairedLifecycleCheck {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun exchange() {
        val args = InstrumentationRegistry.getArguments()
        val peer = requireNotNull(args.getString("peer"))
        val send = args.getString("direction") == "send"
        val app = compose.activity.application as HoppieApplication
        val session = app.nearby.state
        fun click(text: String) = compose.onNodeWithText(text).performClick()
        fun waitFor(check: () -> Boolean) = compose.waitUntil(90000, check)
        val gate = File(app.cacheDir, "paired-lifecycle-code")
        val files = List(2) { File.createTempFile("hoppie-tab-", ".txt", app.cacheDir).apply { writeText(name) } }
        val history = CompletedTransferHistory(app)
        val before = history.load().size
        try {
            gate.delete()
            if (send) {
                click("Send Files")
                val sender = compose.runOnIdle { ViewModelProvider(compose.activity)[SendViewModel::class.java] }
                compose.runOnIdle { sender.addFiles(files.map(Uri::fromFile)) }
                waitFor { sender.state.value.files.size == 2 }
                click("Send")
            } else {
                click("Receive Files")
                waitFor { session.value.endpoints.values.any { it.name == peer } }
                compose.onNode(hasScrollAction()).performScrollToNode(hasText(peer))
                compose.onNode(hasText("Connect") and hasAnySibling(hasText(peer))).performClick()
            }
            waitFor { session.value.phase == Phase.Verify }
            val prompt = session.value
            assertEquals(peer, prompt.peer?.name)
            compose.onNodeWithText(prompt.digits).assertIsDisplayed()
            waitFor { gate.exists() && gate.readText().trim() == prompt.digits }
            click("Accept")
            if (!send) {
                waitFor { compose.onAllNodesWithText("Incoming Files").fetchSemanticsNodes().isNotEmpty() }
                click("Receive Files")
            }
            waitFor { session.value.phase == Phase.Idle }
            compose.onNodeWithText("Transfer Complete!").assertIsDisplayed()
            click("Done")
            click("Transfer")
            val records = history.load()
            assertEquals(before + 1, records.size)
            val newest = records.first()
            assertEquals(peer, newest.peerName)
            assertEquals(!send, newest.received)
            assertTrue(newest.completed)
            assertEquals(2, newest.files.size)
            assertEquals(files.sumOf { it.length() }, newest.totalBytes)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(newest.summaryLine))
            compose.onAllNodesWithText(newest.summaryLine).onFirst().performClick()
            compose.onNodeWithText("Transfer details").assertIsDisplayed()
            compose.onAllNodesWithText(newest.files.first().name).onFirst().assertIsDisplayed()
            click("Close")
        } finally {
            compose.runOnIdle { app.nearby.stop() }
            gate.delete()
            files.forEach { it.delete() }
        }
    }
}
