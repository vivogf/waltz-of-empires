package io.github.ray.greatpowers

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChatCipherTest {
    private val serverUrl = "https://example.com"
    private val roomId = "0123456789abcdeffedcba9876543210"
    private val otherRoomId = "fedcba98765432100123456789abcdef"

    private class Fixture(
        val identities: List<ByteArray>,
        val keys: List<ByteArray>,
        val sessions: List<ChatCipherSession>,
    )

    private fun newId(): String = UUID.randomUUID().toString().also { id ->
        assertTrue(
            Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(id),
        )
    }

    private fun context(seat: Int, server: String = serverUrl, room: String = roomId) =
        ChatCipherContext(server, room, seat)

    private fun fixture(): Fixture {
        val identities = List(2) { TinkChatCipher.createIdentity() }
        val keys = identities.map { TinkChatCipher.publicKey(it) }
        val sessions = identities.mapIndexed { seat, identity ->
            TinkChatCipher.session(context(seat), identity, keys)
        }
        return Fixture(identities, keys, sessions)
    }

    private fun assertRoundTrip(expected: ByteArray, actual: ByteArray) {
        assertTrue(expected.contentEquals(actual))
    }

    @Test
    fun twoSeatsRoundTripAndRereadOwnSentText() {
        val fixture = fixture()
        assertEquals(fixture.sessions[0].verificationCode, fixture.sessions[1].verificationCode)
        assertTrue(Regex("[0-9]{12}").matches(fixture.sessions[0].verificationCode))

        val texts = listOf(
            byteArrayOf(42),
            ByteArray(1024) { (it % 251).toByte() },
            "Привет 👋".encodeToByteArray(),
        )
        for (text in texts) {
            val id = newId()
            val packet = fixture.sessions[0].seal(id, text)
            assertRoundTrip(text, fixture.sessions[1].open(0, id, packet))
            assertRoundTrip(text, fixture.sessions[0].open(0, id, packet))
        }

        val id = newId()
        val packet = fixture.sessions[1].seal(id, texts.last())
        assertRoundTrip(texts.last(), fixture.sessions[0].open(1, id, packet))
    }

    @Test
    fun restoredIdentityCopyOpensAndSeals() {
        val fixture = fixture()
        val text = "Привет 👋".encodeToByteArray()
        val id = newId()
        val packet = fixture.sessions[0].seal(id, text)

        val restored = TinkChatCipher.session(
            context(0),
            fixture.identities[0].copyOf(),
            fixture.keys,
        )
        assertEquals(fixture.sessions[0].verificationCode, restored.verificationCode)
        assertRoundTrip(text, restored.open(0, id, packet))

        val replyId = newId()
        assertRoundTrip(text, fixture.sessions[1].open(0, replyId, restored.seal(replyId, text)))
    }

    @Test
    fun rejectsInvalidSeatSwappedKeysOtherRoomAndOtherServer() {
        val fixture = fixture()
        val id = newId()
        val packet = fixture.sessions[0].seal(id, byteArrayOf(1, 2, 3))

        assertFailsWith<Exception> {
            TinkChatCipher.session(context(2), fixture.identities[0], fixture.keys)
        }
        assertFailsWith<Exception> {
            TinkChatCipher.session(context(-1), fixture.identities[0], fixture.keys)
        }
        assertFailsWith<Exception> {
            TinkChatCipher.session(
                context(0),
                fixture.identities[0],
                listOf(fixture.keys[1], fixture.keys[0]),
            )
        }
        assertFailsWith<Exception> {
            val otherRoom = TinkChatCipher.session(
                context(1, room = otherRoomId),
                fixture.identities[1],
                fixture.keys,
            )
            otherRoom.open(0, id, packet)
        }
        assertFailsWith<Exception> {
            val otherServer = TinkChatCipher.session(
                context(1, server = "https://example.com/other"),
                fixture.identities[1],
                fixture.keys,
            )
            otherServer.open(0, id, packet)
        }
    }

    @Test
    fun rejectsDifferentForeignIdSenderAndInvalidSeat() {
        val fixture = fixture()
        val id = newId()
        val packet = fixture.sessions[0].seal(id, byteArrayOf(4, 5, 6))

        assertFailsWith<Exception> { fixture.sessions[1].open(0, newId(), packet) }
        assertFailsWith<Exception> { fixture.sessions[1].open(1, id, packet) }
        assertFailsWith<Exception> { fixture.sessions[1].open(2, id, packet) }
        assertFailsWith<Exception> { fixture.sessions[1].open(-1, id, packet) }
    }

    @Test
    fun verifiesTheMessageAndBothSealedCopies() {
        val fixture = fixture()
        val id = newId()
        val one = fixture.sessions[0]
        val other = fixture.sessions[1]
        val packet = one.seal(id, "A private order".encodeToByteArray())
        for (at in listOf(0, 1, packet.size / 2, packet.lastIndex)) {
            val damaged = packet.copyOf()
            damaged[at] = (packet[at].toInt() xor 1).toByte()
            for (reader in fixture.sessions) assertFailsWith<Exception> { reader.open(0, id, damaged) }
        }
        assertFailsWith<Exception> { other.open(0, id, packet.copyOf(packet.size - 1)) }
        assertFailsWith<IllegalArgumentException> { one.seal(id, byteArrayOf()) }
        assertFailsWith<IllegalArgumentException> { one.seal(id, ByteArray(1025)) }
    }
}
