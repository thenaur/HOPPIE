package com.example.hoppie.features.send

import android.net.Uri
import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.hoppie.HoppieApplication
import com.example.hoppie.MainActivity
import com.example.hoppie.data.nearby.Phase
import com.example.hoppie.features.receive.ReceiveViewModel
import com.example.hoppie.features.transfers.CompletedTransferHistory
import com.example.hoppie.features.transfers.summaryLine
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PairedOption2Check {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun option2Flow() {
        val args = InstrumentationRegistry.getArguments()
        val peer = requireNotNull(args.getString("peer"))
        val send = args.getString("direction") == "send"
        val sizeMb = args.getString("sizeMb")?.toIntOrNull() ?: 40
        val fileCount = args.getString("fileCount")?.toIntOrNull() ?: 3
        val cancelMidTransfer = args.getString("cancelMidTransfer") == "true"
        val testReopen = args.getString("testReopen") == "true"

        val app = compose.activity.application as HoppieApplication
        val session = app.nearby.state
        val history = CompletedTransferHistory(app)
        val before = history.load().size
        val gate = File(app.cacheDir, "paired-lifecycle-code")
        val payloadFiles = if (send) List(fileCount) { createRandomFile(app.cacheDir, sizeMb, it) } else emptyList()

        fun click(text: String) = compose.onNodeWithText(text).performClick()
        fun hasTextNode(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        fun waitFor(timeoutMs: Long = 120_000, check: () -> Boolean) = compose.waitUntil(timeoutMs, check)
        fun isTransferActive(): Boolean = compose.runOnIdle {
            if (send) {
                ViewModelProvider(compose.activity)[SendViewModel::class.java].state.value.transfer?.active == true
            } else {
                ViewModelProvider(compose.activity)[ReceiveViewModel::class.java].state.value.transfer?.active == true
            }
        }

        try {
            gate.delete()
            compose.activity.runOnUiThread {
                compose.activity.setTurnScreenOn(true)
                compose.activity.setShowWhenLocked(true)
                compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            waitFor { hasTextNode("Send Files") && hasTextNode("Receive Files") }
            if (send) {
                click("Send Files")
                val sender = compose.runOnIdle { ViewModelProvider(compose.activity)[SendViewModel::class.java] }
                compose.runOnIdle { sender.addFiles(payloadFiles.map(Uri::fromFile)) }
                waitFor { sender.state.value.files.size == fileCount }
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
            Log.i("HoppieTabCheck", "VERIFY ${prompt.digits} role=${if (send) "send" else "receive"} peer=$peer")
            waitFor { gate.exists() && gate.readText().trim() == prompt.digits }
            click("Accept")

            if (!send) {
                waitFor { hasTextNode("Incoming Files") }
                click("Receive Files")
            }

            waitFor { isTransferActive() || session.value.phase == Phase.Idle }

            val activeTitle = if (send) {
                if (fileCount == 1) "Sending 1 file" else "Sending $fileCount files"
            } else {
                if (fileCount == 1) "Receiving 1 file" else "Receiving $fileCount files"
            }
            var exercisedTransfersShortcut = false
            var exercisedOngoingCard = false
            var exercisedReturnToActive = false
            var exercisedReopenDuringActive = false

            var exercisedCancelMidTransfer = false

            if (isTransferActive() && hasTextNode("Transfers")) {
                exercisedTransfersShortcut = true
                compose.onNodeWithText("Transfers").performClick()
                compose.onNodeWithText("Ongoing").assertIsSelected()
                if (hasTextNode(activeTitle)) {
                    exercisedOngoingCard = true
                    compose.onNodeWithText(activeTitle).assertIsDisplayed()
                    compose.onNodeWithText("Return to active transfer").assertIsDisplayed()
                    if (!cancelMidTransfer) {
                        compose.onNodeWithText("Completed").performClick()
                        compose.onNodeWithText("Ongoing").performClick()
                    }
                }
                if (hasTextNode(activeTitle)) {
                    exercisedReturnToActive = true
                    compose.onNodeWithText(activeTitle).performClick()
                    assertTrue(hasTextNode("Transferring Files") || hasTextNode("Transfer Complete!") || hasTextNode("Cancel Transfer"))
                }
                if (cancelMidTransfer && send && isTransferActive() && hasTextNode("Cancel Transfer")) {
                    exercisedCancelMidTransfer = true
                    Log.i("HoppieTabCheck", "CANCEL_MID_TRANSFER")
                    compose.onNodeWithText("Cancel Transfer").performClick()
                } else if (testReopen && isTransferActive()) {
                    exercisedReopenDuringActive = true
                    compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                    compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                    compose.onNodeWithText("Ongoing").assertIsSelected()
                    if (hasTextNode(activeTitle)) {
                        compose.onNodeWithText(activeTitle).performClick()
                    }
                }
            }

            val summary =
                "LIVE_CHECKS role=${if (send) "send" else "receive"} shortcut=$exercisedTransfersShortcut card=$exercisedOngoingCard return=$exercisedReturnToActive reopen=$exercisedReopenDuringActive cancel=$exercisedCancelMidTransfer"
            Log.i("HoppieTabCheck", summary)
            File(app.cacheDir, "paired-option2-result").writeText(summary)
            if (sizeMb >= 30) {
                assertTrue("Expected Transfers shortcut to be exercised ($summary)", exercisedTransfersShortcut)
                assertTrue("Expected Ongoing card to be exercised ($summary)", exercisedOngoingCard)
                assertTrue("Expected return to active screen to be exercised ($summary)", exercisedReturnToActive)
                if (testReopen && !cancelMidTransfer) {
                    assertTrue("Expected reopen during active transfer to be exercised ($summary)", exercisedReopenDuringActive)
                }
                if (cancelMidTransfer && send) {
                    assertTrue("Expected mid-transfer cancel to be exercised ($summary)", exercisedCancelMidTransfer)
                }
            }

            if (cancelMidTransfer) {
                waitFor { !isTransferActive() }
                if (hasTextNode("Done")) {
                    click("Done")
                } else if (hasTextNode("Back to Send Files")) {
                    click("Back to Send Files")
                } else if (hasTextNode("Back to Receive Files")) {
                    click("Back to Receive Files")
                } else if (hasTextNode("Cancel Transfer")) {
                    click("Cancel Transfer")
                    if (hasTextNode("Leave transfer")) {
                        click("Leave transfer")
                    }
                }
                if (!hasTextNode("Transfer") &&
                    compose.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isNotEmpty()
                ) {
                    compose.onNodeWithContentDescription("Back").performClick()
                }
                waitFor { hasTextNode("Transfer") }
                click("Transfer")
                compose.onNodeWithText("Ongoing").performClick()
                compose.onNodeWithText("No ongoing transfers.").assertIsDisplayed()
                compose.onNodeWithText("Failed").performClick()
                val records = history.load()
                if (send) {
                    assertEquals(before + 1, records.size)
                    assertFalse(records.first().completed)
                    compose.onNode(hasScrollAction()).performScrollToNode(hasText(records.first().summaryLine))
                    compose.onAllNodesWithText(records.first().summaryLine).onFirst().assertIsDisplayed()
                } else if (records.size > before) {
                    assertFalse(records.first().completed)
                }
            } else {
                waitFor { session.value.phase == Phase.Idle && !isTransferActive() }
                waitFor {
                    hasTextNode("Done") ||
                        hasTextNode("Home") ||
                        (hasTextNode("Send Files") && hasTextNode("Receive Files"))
                }
                if (hasTextNode("Done")) {
                    click("Done")
                } else if (!hasTextNode("Send Files") && hasTextNode("Home")) {
                    click("Home")
                }
                if (testReopen) {
                    waitFor { hasTextNode("Send Files") && hasTextNode("Receive Files") }
                    compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
                    compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                    compose.onNodeWithText("Send Files").assertIsDisplayed()
                    compose.onNodeWithText("Receive Files").assertIsDisplayed()
                }
                if (hasTextNode("Transfer")) {
                    click("Transfer")
                }
                compose.onNodeWithText("Ongoing").performClick()
                compose.onNodeWithText("No ongoing transfers.").assertIsDisplayed()
                compose.onNodeWithText("Completed").performClick()

                val records = history.load()
                assertEquals(before + 1, records.size)
                val newest = records.first()
                assertEquals(peer, newest.peerName)
                assertEquals(!send, newest.received)
                assertTrue(newest.completed)
                assertEquals(fileCount, newest.files.size)
                if (payloadFiles.isNotEmpty()) {
                    assertEquals(payloadFiles.sumOf { it.length() }, newest.totalBytes)
                }
                compose.onNode(hasScrollAction()).performScrollToNode(hasText(newest.summaryLine))
                compose.onAllNodesWithText(newest.summaryLine).onFirst().assertIsDisplayed()
            }
        } finally {
            compose.runOnIdle {
                app.nearby.stop()
                app.nearby.clearNotice()
            }
            gate.delete()
            payloadFiles.forEach { it.delete() }
        }
    }

    private fun createRandomFile(dir: File, sizeMb: Int, index: Int): File {
        val file = File.createTempFile("hoppie-opt2-$index-", ".bin", dir)
        val rng = Random(System.nanoTime() + index)
        val chunk = ByteArray(1024 * 1024)
        FileOutputStream(file).use { out ->
            repeat(sizeMb) {
                rng.nextBytes(chunk)
                out.write(chunk)
            }
        }
        return file
    }
}
