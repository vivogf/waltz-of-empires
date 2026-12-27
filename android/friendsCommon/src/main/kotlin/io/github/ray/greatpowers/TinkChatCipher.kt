package io.github.ray.greatpowers

import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.Key
import com.google.crypto.tink.KeyStatus
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.PublicKeySign
import com.google.crypto.tink.PublicKeyVerify
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.signature.Ed25519Parameters
import com.google.crypto.tink.signature.Ed25519PublicKey
import com.google.crypto.tink.signature.PredefinedSignatureParameters
import com.google.crypto.tink.signature.SignatureConfig
import com.google.crypto.tink.util.Bytes
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * One identity per installation and room. Private keysets cross only the in-memory
 * boundary to ChatVault. The wire format accepts exactly two raw public keys.
 * Players compare the code outside the server before trusting these keys.
 */
internal object TinkChatCipher : ChatCipher {
    private const val VERSION: Byte = 1
    private const val KEY_BYTES = 32
    private const val SIGNATURE_BYTES = 64
    private const val MAX_TEXT = 1024
    private val messageId = Regex("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
    private val room = Regex("[a-zA-Z0-9_-]{1,128}")
    private val encryption = HpkeParameters.builder()
        .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
        .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
        .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
        .setVariant(HpkeParameters.Variant.NO_PREFIX)
        .build()
    private val signing = PredefinedSignatureParameters.ED25519WithRawOutput
    private val registry by lazy {
        HybridConfig.register()
        SignatureConfig.register()
        RegistryConfiguration.get()
    }

    override fun createIdentity(): ByteArray {
        val box = KeysetHandle.generateNew(encryption, registry)
        val pen = KeysetHandle.generateNew(signing, registry)
        val access = InsecureSecretKeyAccess.get()
        val a = TinkProtoKeysetFormat.serializeKeyset(box, access)
        val b = TinkProtoKeysetFormat.serializeKeyset(pen, access)
        return try {
            ByteBuffer.allocate(5 + a.size + b.size)
                .put(VERSION).putInt(a.size).put(a).put(b).array()
        } finally {
            a.fill(0)
            b.fill(0)
        }
    }

    private class Identity(val box: KeysetHandle, val pen: KeysetHandle) {
        fun publish(): ByteArray {
            val hpke = box.publicKeysetHandle.primary.key as HpkePublicKey
            val ed = pen.publicKeysetHandle.primary.key as Ed25519PublicKey
            return byteArrayOf(VERSION) + hpke.publicKeyBytes.toByteArray() + ed.publicKeyBytes.toByteArray()
        }
    }

    private fun read(identity: ByteArray): Identity {
        require(identity.size in 7..4096)
        val data = ByteBuffer.wrap(identity)
        require(data.get() == VERSION)
        val size = data.int
        require(size in 1 until data.remaining())
        fun part(length: Int): KeysetHandle {
            val raw = ByteArray(length)
            data.get(raw)
            return try {
                val handle = TinkProtoKeysetFormat.parseKeyset(raw, InsecureSecretKeyAccess.get(), registry)
                require(handle.size() == 1 && handle.primary.status == KeyStatus.ENABLED)
                handle
            } finally {
                raw.fill(0)
            }
        }
        val box = part(size)
        val pen = part(data.remaining())
        require(box.primary.key.parameters == encryption && pen.primary.key.parameters == signing)
        return Identity(box, pen)
    }

    override fun publicKey(identity: ByteArray): ByteArray = read(identity).publish()

    private fun handle(key: Key) = KeysetHandle.newBuilder()
        .addEntry(KeysetHandle.importKey(key).withRandomId().makePrimary()).build()

    override fun session(context: ChatCipherContext, identity: ByteArray, keys: List<ByteArray>): ChatCipherSession {
        val (url, game, me) = context
        val uri = URI(url)
        require(uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && url.length <= 512 && room.matches(game))
        require(me in 0..1 && keys.size == 2)
        val mine = read(identity)
        val public = keys.map {
            require(it.size == 1 + 2 * KEY_BYTES && it[0] == VERSION)
            it.copyOf()
        }
        require(MessageDigest.isEqual(public[me], mine.publish()))
        val boxes = public.map { Bytes.copyFrom(it, 1, KEY_BYTES) }
        val pens = public.map { Bytes.copyFrom(it, 1 + KEY_BYTES, KEY_BYTES) }
        require(boxes[0] != boxes[1] && pens[0] != pens[1])
        val transcript = MessageDigest.getInstance("SHA-256").run {
            update("Waltz chat v1\u0000$url\u0000$game\u0000".toByteArray())
            public.forEach { update(it) }
            digest()
        }
        return Session(
            me, transcript,
            mine.box.getPrimitive(registry, HybridDecrypt::class.java),
            mine.pen.getPrimitive(registry, PublicKeySign::class.java),
            boxes.map { handle(HpkePublicKey.create(encryption, it, null)).getPrimitive(registry, HybridEncrypt::class.java) },
            pens.map { handle(Ed25519PublicKey.create(Ed25519Parameters.Variant.NO_PREFIX, it, null)).getPrimitive(registry, PublicKeyVerify::class.java) },
        )
    }

    private class Session(
        val me: Int,
        val transcript: ByteArray,
        val decryptor: HybridDecrypt,
        val signer: PublicKeySign,
        val boxes: List<HybridEncrypt>,
        val verifiers: List<PublicKeyVerify>,
    ) : ChatCipherSession {
        override val verificationCode = ((ByteBuffer.wrap(transcript).long ushr 1) % 1_000_000_000_000L)
            .toString().padStart(12, '0')

        private fun context(seat: Int, id: String): ByteArray {
            require(seat in 0..1 && messageId.matches(id))
            return transcript + seat.toByte() + id.toByteArray()
        }

        // Each seat gets a separate HPKE ciphertext of the same size. This lets
        // the sender reopen history without storing a local copy of the text.
        // The sender signs the context and both ciphertexts together.
        override fun seal(id: String, plaintext: ByteArray): ByteArray {
            require(plaintext.size in 1..MAX_TEXT)
            val aad = context(me, id)
            val body = byteArrayOf(VERSION) + boxes[0].encrypt(plaintext, aad + 0.toByte()) +
                boxes[1].encrypt(plaintext, aad + 1.toByte())
            return body + signer.sign(aad + body)
        }

        override fun open(senderSeat: Int, id: String, packet: ByteArray): ByteArray {
            val aad = context(senderSeat, id)
            require(packet.size in 1 + SIGNATURE_BYTES + 2..4096 && packet[0] == VERSION)
            val end = packet.size - SIGNATURE_BYTES
            require((end - 1) % 2 == 0)
            val body = packet.copyOf(end)
            verifiers[senderSeat].verify(packet.copyOfRange(end, packet.size), aad + body)
            val size = (end - 1) / 2
            val start = 1 + size * me
            return decryptor.decrypt(body.copyOfRange(start, start + size), aad + me.toByte())
                .also { require(it.size in 1..MAX_TEXT) }
        }
    }
}
