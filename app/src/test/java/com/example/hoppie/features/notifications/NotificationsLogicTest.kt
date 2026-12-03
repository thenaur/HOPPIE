package com.example.hoppie.features.notifications

import com.example.hoppie.core.components.HoppieNotice
import com.example.hoppie.data.nearby.AcceptOutcome
import com.example.hoppie.data.nearby.NearbyRole
import com.example.hoppie.data.nearby.NearbySession
import com.example.hoppie.data.nearby.NearbyTransport
import com.example.hoppie.data.nearby.NearbyTransportMode
import com.example.hoppie.data.nearby.Peer
import com.example.hoppie.data.nearby.Phase
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationsLogicTest {

    @Test
    fun connectionFailedNoticeHasExpectedPromptMessage() {
        val notice = HoppieNotice.ConnectionFailed()
        assertEquals("Connection failed. Tap rescan when ready to send again.", notice.message)
    }

    @Test
    fun nearbySessionEmitsConnectionFailedWhenConnectionAttemptFails() {
        val radio = StubTransport()
        val session = NearbySession(radio) {}
        val peer = Peer("ep-1", "Haidie")

        session.start(NearbyRole.Discoverer)
        radio.events.started()
        radio.events.found(peer)
        session.request(peer.id)
        radio.events.result(peer.id, "Could not connect. Please try again.")

        assertEquals(Phase.Idle, session.state.value.phase)
        assertEquals(HoppieNotice.ConnectionFailed(), session.state.value.cardNotice)
    }

    @Test
    fun nearbySessionEmitsConnectionLostWhenSenderStopsWhileConnected() {
        val radio = StubTransport()
        val session = NearbySession(radio) {}
        val peer = Peer("ep-2", "Athena")

        session.start(NearbyRole.Discoverer)
        radio.events.started()
        radio.events.found(peer)
        session.request(peer.id)
        radio.events.initiated(peer, "1234")
        session.decide(session.state.value, true)
        radio.events.result(peer.id, null)
        assertEquals(Phase.Connected, session.state.value.phase)

        radio.events.disconnected(peer.id)
        assertEquals(Phase.Idle, session.state.value.phase)
        assertEquals(HoppieNotice.ConnectionLost(), session.state.value.cardNotice)
    }

    private class StubTransport : NearbyTransport {
        lateinit var events: NearbyTransport.Events
        override fun start(role: NearbyRole, mode: NearbyTransportMode, events: NearbyTransport.Events) {
            this.events = events
        }
        override fun request(id: String, events: NearbyTransport.Events) {}
        override fun accept(id: String, events: NearbyTransport.Events) {}
        override fun reject(id: String, onComplete: (String?) -> Unit) = onComplete(null)
        override fun stopSearch(role: NearbyRole) {}
        override fun close() {}
    }
}
