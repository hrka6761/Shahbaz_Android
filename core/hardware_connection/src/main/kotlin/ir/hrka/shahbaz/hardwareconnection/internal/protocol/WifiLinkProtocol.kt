package ir.hrka.shahbaz.hardwareconnection.internal.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ceil
import kotlin.math.floor

internal enum class WifiPacketType(val wireValue: Int) {
    HEARTBEAT(1), MANUAL_CONTROL(2), VEHICLE_COMMAND(3),
    TELEMETRY(4), START_CONTROL(5), STOP_CONTROL(6);

    companion object {
        fun fromWire(value: Int): WifiPacketType =
            entries.firstOrNull { it.wireValue == value }
                ?: throw IllegalArgumentException("Unknown Wi-Fi packet type: $value")
    }
}

internal enum class WifiSignalQuality(val wireValue: Int) {
    UNKNOWN(0), GOOD(1), WEAK(2), CRITICAL(3);

    companion object {
        fun fromWire(value: Int): WifiSignalQuality =
            entries.firstOrNull { it.wireValue == value }
                ?: throw IllegalArgumentException("Unknown signal quality: $value")
    }
}

internal enum class WifiVehicleCommand(val wireValue: Int) {
    ARM(1), DISARM(2), TAKEOFF(3), LAND(4), TAKEOVER_CONTROL(5),
}

internal data class WifiAuthChallenge(
    val deviceId: ByteArray,
    val bootNonce: ByteArray,
    val serverNonce: ByteArray,
    val sessionId: UInt,
)

internal data class WifiAuthResponse(
    val clientId: UInt,
    val clientNonce: ByteArray,
    val clientProof: ByteArray,
)

internal data class WifiServerProof(val sessionId: UInt, val proof: ByteArray)

internal data class WifiPacket(
    val type: WifiPacketType,
    val clientId: UInt,
    val sessionId: UInt,
    val sequence: UInt,
    val payload: ByteArray,
)

internal data class WifiTelemetry(
    val timestampUs: Long,
    val validityFlags: Int,
    val altitudeMeters: Float?,
    val flightTimeSeconds: Long?,
    val rssiDbm: Int?,
    val signalQuality: WifiSignalQuality?,
    val accelerationMetersPerSecondSquared: List<Float>?,
    val angularRateRadiansPerSecond: List<Float>?,
    val barometerAltitudeMeters: Float?,
    val distanceMeters: Float?,
    val temperatureCelsius: Float?,
    val humidityPercent: Float?,
)

/**
 * Wi-Fi UDP v1 wire contract. It is intentionally separate from the USB serial
 * Protocol v2 implemented by FrameCodec and BoardProtocolSession.
 */
internal object WifiLinkProtocol {
    const val SHA256_SIZE = 32
    const val TAG_SIZE = 16
    const val CRC_SIZE = 2
    const val MAX_PAYLOAD_SIZE = 256
    const val HEADER_SIZE = 18
    const val MAX_PACKET_SIZE = HEADER_SIZE + MAX_PAYLOAD_SIZE + CRC_SIZE + TAG_SIZE
    const val PBKDF2_ITERATIONS = 100_000
    const val TELEMETRY_SIZE = 45
    const val HANDSHAKE_CHALLENGE_SIZE = 46
    const val HANDSHAKE_RESPONSE_SIZE = 56
    const val HANDSHAKE_SERVER_PROOF_SIZE = 40

    private val magic = byteArrayOf(0x53, 0x48)
    private val wifiSaltLabel = "SHAHBAZ-WIFI-V1".encodeToByteArray()
    private val authTranscriptLabel =
        "SHAHBAZ-AUTH-V1".encodeToByteArray() + byteArrayOf(0)
    private val sessionInfoLabel = "SHAHBAZ-SESSION1".encodeToByteArray()

    fun derivePairingKey(passphraseUtf8: ByteArray, deviceId: ByteArray): ByteArray {
        require(passphraseUtf8.size in 8..63) { "Wi-Fi passphrase must be 8..63 UTF-8 bytes" }
        require(deviceId.size == 6) { "Device ID must contain six bytes" }
        return pbkdf2Sha256(passphraseUtf8, wifiSaltLabel + deviceId, PBKDF2_ITERATIONS)
    }

    fun decodeChallenge(frame: ByteArray): WifiAuthChallenge {
        require(frame.size == HANDSHAKE_CHALLENGE_SIZE) { "Invalid challenge frame length" }
        val input = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        requireMagic(input, 1)
        val deviceId = ByteArray(6).also { input.get(it) }
        val bootNonce = ByteArray(16).also { input.get(it) }
        val serverNonce = ByteArray(16).also { input.get(it) }
        val sessionId = input.int.toUInt()
        require(sessionId != 0u) { "Session ID must not be zero" }
        return WifiAuthChallenge(deviceId, bootNonce, serverNonce, sessionId)
    }

    fun encodeChallenge(challenge: WifiAuthChallenge): ByteArray {
        require(challenge.deviceId.size == 6)
        require(challenge.bootNonce.size == 16 && challenge.serverNonce.size == 16)
        require(challenge.sessionId != 0u)
        return ByteBuffer.allocate(HANDSHAKE_CHALLENGE_SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(magic).put(1).put(1)
            .put(challenge.deviceId).put(challenge.bootNonce).put(challenge.serverNonce)
            .putInt(challenge.sessionId.toInt()).array()
    }

    fun buildClientResponse(
        pairingKey: ByteArray,
        challenge: WifiAuthChallenge,
        clientId: UInt,
        clientNonce: ByteArray,
    ): WifiAuthResponse {
        require(pairingKey.size == SHA256_SIZE && clientId != 0u && clientNonce.size == 16)
        val proof = hmacSha256(
            pairingKey,
            transcript(challenge, clientId, clientNonce, "CLIENT-PROOF-V1"),
        )
        return WifiAuthResponse(clientId, clientNonce.copyOf(), proof)
    }

    fun encodeResponse(response: WifiAuthResponse): ByteArray {
        require(response.clientId != 0u && response.clientNonce.size == 16)
        require(response.clientProof.size == SHA256_SIZE)
        return ByteBuffer.allocate(HANDSHAKE_RESPONSE_SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(magic).put(1).put(2).putInt(response.clientId.toInt())
            .put(response.clientNonce).put(response.clientProof).array()
    }

    fun decodeServerProof(frame: ByteArray): WifiServerProof {
        require(frame.size == HANDSHAKE_SERVER_PROOF_SIZE) { "Invalid server-proof frame length" }
        val input = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        requireMagic(input, 3)
        val sessionId = input.int.toUInt()
        require(sessionId != 0u)
        return WifiServerProof(sessionId, ByteArray(SHA256_SIZE).also { input.get(it) })
    }

    fun encodeServerProof(sessionId: UInt, proof: ByteArray): ByteArray {
        require(sessionId != 0u && proof.size == SHA256_SIZE)
        return ByteBuffer.allocate(HANDSHAKE_SERVER_PROOF_SIZE).order(ByteOrder.BIG_ENDIAN)
            .put(magic).put(1).put(3).putInt(sessionId.toInt()).put(proof).array()
    }

    fun verifyServerProof(
        pairingKey: ByteArray,
        challenge: WifiAuthChallenge,
        response: WifiAuthResponse,
        serverProofFrame: ByteArray,
    ): ByteArray {
        require(pairingKey.size == SHA256_SIZE)
        val serverProof = decodeServerProof(serverProofFrame)
        require(serverProof.sessionId == challenge.sessionId) { "Server proof session mismatch" }
        val salt = challenge.bootNonce + challenge.serverNonce + response.clientNonce
        val info = sessionInfoLabel + challenge.deviceId +
            response.clientId.toBigEndianBytes() + challenge.sessionId.toBigEndianBytes()
        val sessionKey = hkdfSha256(pairingKey, salt, info)
        val expected = hmacSha256(
            sessionKey,
            transcript(challenge, response.clientId, response.clientNonce, "SERVER-PROOF-V1"),
        )
        val valid = MessageDigest.isEqual(expected, serverProof.proof)
        expected.fill(0)
        if (!valid) {
            sessionKey.fill(0)
            throw IllegalArgumentException("Server authentication proof is invalid")
        }
        return sessionKey
    }

    fun encodePacket(
        sessionKey: ByteArray,
        clientId: UInt,
        sessionId: UInt,
        sequence: UInt,
        type: WifiPacketType,
        payload: ByteArray = byteArrayOf(),
    ): ByteArray {
        require(sessionKey.size == SHA256_SIZE)
        require(clientId != 0u && sessionId != 0u && payload.size <= MAX_PAYLOAD_SIZE)
        val dataLength = HEADER_SIZE + payload.size
        val authenticatedLength = dataLength + CRC_SIZE
        val output = ByteBuffer.allocate(authenticatedLength + TAG_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .put(magic).put(1).put(type.wireValue.toByte())
            .putInt(clientId.toInt()).putInt(sessionId.toInt())
            .putInt(sequence.toInt()).putShort(payload.size.toShort()).put(payload)
            .array()
        val crc = crc16CcittFalse(output, dataLength)
        output[dataLength] = (crc ushr 8).toByte()
        output[dataLength + 1] = crc.toByte()
        // CRC detects transmission errors; HMAC remains the keyed authenticity
        // and replay-security mechanism and covers the CRC field as well.
        val tag = hmacSha256(sessionKey, output.copyOfRange(0, authenticatedLength))
        tag.copyInto(output, authenticatedLength, 0, TAG_SIZE)
        tag.fill(0)
        return output
    }

    fun decodePacket(
        sessionKey: ByteArray,
        expectedClientId: UInt,
        expectedSessionId: UInt,
        frame: ByteArray,
        previousSequence: UInt? = null,
    ): WifiPacket {
        require(sessionKey.size == SHA256_SIZE)
        require(frame.size in (HEADER_SIZE + CRC_SIZE + TAG_SIZE)..MAX_PACKET_SIZE)
        val input = ByteBuffer.wrap(frame).order(ByteOrder.BIG_ENDIAN)
        require(input.get() == magic[0] && input.get() == magic[1]) { "Invalid packet magic" }
        require(input.get().toInt() == 1) { "Unsupported Wi-Fi protocol version" }
        val type = WifiPacketType.fromWire(input.get().toInt() and 0xFF)
        val clientId = input.int.toUInt()
        val sessionId = input.int.toUInt()
        val sequence = input.int.toUInt()
        val payloadLength = input.short.toUShort().toInt()
        require(payloadLength <= MAX_PAYLOAD_SIZE)
        val dataLength = HEADER_SIZE + payloadLength
        val authenticatedLength = dataLength + CRC_SIZE
        require(frame.size == authenticatedLength + TAG_SIZE) { "Packet length does not match header" }
        val receivedCrc = ((frame[dataLength].toInt() and 0xFF) shl 8) or
            (frame[dataLength + 1].toInt() and 0xFF)
        require(receivedCrc == crc16CcittFalse(frame, dataLength)) {
            "Packet CRC-16/CCITT-FALSE mismatch"
        }
        require(clientId == expectedClientId && sessionId == expectedSessionId) {
            "Packet belongs to another client or session"
        }
        if (previousSequence != null) {
            require(isSequenceNewer(sequence, previousSequence)) { "Packet replay or stale sequence" }
        }
        val expectedTag = hmacSha256(sessionKey, frame.copyOfRange(0, authenticatedLength))
        val receivedTag = frame.copyOfRange(authenticatedLength, frame.size)
        val valid = MessageDigest.isEqual(expectedTag.copyOf(TAG_SIZE), receivedTag)
        expectedTag.fill(0)
        receivedTag.fill(0)
        require(valid) { "Packet authentication tag is invalid" }
        return WifiPacket(
            type, clientId, sessionId, sequence,
            frame.copyOfRange(HEADER_SIZE, authenticatedLength),
        )
    }

    /** CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF, refin/refout=false, xorout=0. */
    fun crc16CcittFalse(data: ByteArray, length: Int = data.size): Int {
        require(length in 0..data.size)
        var crc = 0xFFFF
        for (index in 0 until length) {
            crc = crc xor ((data[index].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }

    fun isSequenceNewer(candidate: UInt, previous: UInt): Boolean {
        val delta = candidate - previous
        return delta != 0u && delta < 0x8000_0000u
    }

    fun encodeManualControl(
        roll: Float,
        pitch: Float,
        yaw: Float,
        throttle: Float,
    ): ByteArray {
        val axes = listOf(roll, pitch, yaw)
        require(axes.all { it.isFinite() && it in -1.0F..1.0F })
        require(throttle.isFinite() && throttle in 0.0F..1.0F)
        val q15 = axes.map { roundAwayFromZero(it * 32768.0F).coerceIn(-32768, 32767) }
        val throttleQ16 = roundAwayFromZero(throttle * 65535.0F).coerceIn(0, 65535)
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putShort(q15[0].toShort()).putShort(q15[1].toShort())
            .putShort(q15[2].toShort()).putShort(throttleQ16.toShort()).array()
    }

    fun encodeVehicleCommand(
        command: WifiVehicleCommand,
        parameters: FloatArray = FloatArray(7),
    ): ByteArray {
        require(parameters.size == 7 && parameters.all { it.isFinite() })
        val output = ByteBuffer.allocate(29).order(ByteOrder.BIG_ENDIAN)
        output.put(command.wireValue.toByte())
        parameters.forEach { output.putFloat(it) }
        return output.array()
    }

    fun decodeTelemetry(payload: ByteArray): WifiTelemetry {
        require(payload.size == TELEMETRY_SIZE) { "Invalid telemetry payload length" }
        val input = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        require(input.get() == 'T'.code.toByte() && input.get() == 'L'.code.toByte())
        require(input.get().toInt() == 1) { "Unsupported telemetry version" }
        val flags = input.short.toUShort().toInt()
        val timestampUs = input.long
        require(timestampUs >= 0L) { "Invalid monotonic timestamp" }

        val altitudeMm = input.int
        val flightTimeSeconds = input.int.toUInt().toLong()
        val rssi = input.get().toInt()
        val qualityRaw = input.get().toInt() and 0xFF
        val acceleration = List(3) { input.short.toInt() / 1000.0F }
        val angularRate = List(3) { input.short.toInt() / 1000.0F }
        val barometerAltitudeMm = input.int
        val distanceMm = input.short.toUShort().toInt()
        val temperatureCenti = input.short.toInt()
        val humidityCenti = input.short.toUShort().toInt()

        val linkValid = flags and (1 shl 2) != 0
        return WifiTelemetry(
            timestampUs = timestampUs,
            validityFlags = flags,
            altitudeMeters = altitudeMm.takeIf { flags and 1 != 0 }?.div(1000.0F),
            flightTimeSeconds = flightTimeSeconds.takeIf { flags and (1 shl 1) != 0 },
            rssiDbm = rssi.takeIf { linkValid },
            signalQuality = if (linkValid) WifiSignalQuality.fromWire(qualityRaw) else null,
            accelerationMetersPerSecondSquared =
                acceleration.takeIf { flags and (1 shl 3) != 0 },
            angularRateRadiansPerSecond =
                angularRate.takeIf { flags and (1 shl 4) != 0 },
            barometerAltitudeMeters =
                barometerAltitudeMm.takeIf { flags and (1 shl 5) != 0 }?.div(1000.0F),
            distanceMeters =
                distanceMm.takeIf { flags and (1 shl 6) != 0 }?.div(1000.0F),
            temperatureCelsius =
                temperatureCenti.takeIf { flags and (1 shl 7) != 0 }?.div(100.0F),
            humidityPercent =
                humidityCenti.takeIf { flags and (1 shl 7) != 0 }?.div(100.0F),
        )
    }

    internal fun pbkdf2Sha256(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        require(password.isNotEmpty() && salt.isNotEmpty() && iterations > 0)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val firstBlock = ByteBuffer.allocate(salt.size + 4).order(ByteOrder.BIG_ENDIAN)
            .put(salt).putInt(1).array()
        var u = mac.doFinal(firstBlock)
        val output = u.copyOf()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (index in output.indices) {
                output[index] = (output[index].toInt() xor u[index].toInt()).toByte()
            }
        }
        firstBlock.fill(0)
        u.fill(0)
        return output
    }

    internal fun hkdfSha256(inputKey: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val pseudorandomKey = hmacSha256(salt, inputKey)
        val expandInput = info + byteArrayOf(1)
        val output = hmacSha256(pseudorandomKey, expandInput)
        pseudorandomKey.fill(0)
        expandInput.fill(0)
        return output
    }

    internal fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun transcript(
        challenge: WifiAuthChallenge,
        clientId: UInt,
        clientNonce: ByteArray,
        proofLabel: String,
    ): ByteArray {
        require(authTranscriptLabel.size == 16)
        val label = proofLabel.encodeToByteArray()
        return ByteBuffer.allocate(16 + 6 + 16 + 16 + 16 + 4 + 4 + label.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(authTranscriptLabel)
            .put(challenge.deviceId)
            .put(challenge.bootNonce)
            .put(challenge.serverNonce)
            .put(clientNonce)
            .putInt(clientId.toInt())
            .putInt(challenge.sessionId.toInt())
            .put(label)
            .array()
    }

    private fun requireMagic(input: ByteBuffer, expectedType: Int) {
        require(input.get() == magic[0] && input.get() == magic[1]) { "Invalid handshake magic" }
        require(input.get().toInt() == 1) { "Unsupported handshake version" }
        require(input.get().toInt() == expectedType) { "Unexpected handshake message type" }
    }

    private fun UInt.toBigEndianBytes(): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(toInt()).array()

    private fun roundAwayFromZero(value: Float): Int =
        if (value >= 0.0F) floor(value.toDouble() + 0.5).toInt() else ceil(value.toDouble() - 0.5).toInt()
}

/** Client-side Wi-Fi session. The caller passes the same passphrase used for SoftAP joining. */
internal class WifiLinkSession(
    passphraseUtf8: ByteArray,
    val clientId: UInt,
    private val random: SecureRandom = SecureRandom(),
) : AutoCloseable {
    private var passphrase = passphraseUtf8.copyOf()
    private var pairingKey: ByteArray? = null
    private var challenge: WifiAuthChallenge? = null
    private var response: WifiAuthResponse? = null
    private var sessionKey: ByteArray? = null
    private var nextOutboundSequence = 1u
    private var lastInboundSequence: UInt? = null

    init {
        require(clientId != 0u)
        require(passphrase.size in 8..63)
    }

    val sessionId: UInt?
        get() = challenge?.sessionId?.takeIf { sessionKey != null }

    fun respondToChallenge(challengeFrame: ByteArray): ByteArray {
        check(sessionKey == null) { "Session is already authenticated" }
        val decodedChallenge = WifiLinkProtocol.decodeChallenge(challengeFrame)
        val key = WifiLinkProtocol.derivePairingKey(passphrase, decodedChallenge.deviceId)
        val nonce = ByteArray(16).also { random.nextBytes(it) }
        val clientResponse = WifiLinkProtocol.buildClientResponse(
            key, decodedChallenge, clientId, nonce,
        )
        challenge = decodedChallenge
        pairingKey = key
        response = clientResponse
        return WifiLinkProtocol.encodeResponse(clientResponse)
    }

    fun acceptServerProof(serverProofFrame: ByteArray) {
        val currentChallenge = checkNotNull(challenge) { "No challenge has been received" }
        val currentResponse = checkNotNull(response) { "No client response has been sent" }
        val currentPairingKey = checkNotNull(pairingKey) { "Pairing key is unavailable" }
        sessionKey = WifiLinkProtocol.verifyServerProof(
            currentPairingKey, currentChallenge, currentResponse, serverProofFrame,
        )
        currentPairingKey.fill(0)
        pairingKey = null
        passphrase.fill(0)
        passphrase = byteArrayOf()
    }

    fun startControl(): ByteArray = encode(WifiPacketType.START_CONTROL)
    fun stopControl(): ByteArray = encode(WifiPacketType.STOP_CONTROL)
    fun heartbeat(): ByteArray = encode(WifiPacketType.HEARTBEAT)

    fun manualControl(roll: Float, pitch: Float, yaw: Float, throttle: Float): ByteArray =
        encode(
            WifiPacketType.MANUAL_CONTROL,
            WifiLinkProtocol.encodeManualControl(roll, pitch, yaw, throttle),
        )

    fun vehicleCommand(
        command: WifiVehicleCommand,
        parameters: FloatArray = FloatArray(7),
    ): ByteArray = encode(
        WifiPacketType.VEHICLE_COMMAND,
        WifiLinkProtocol.encodeVehicleCommand(command, parameters),
    )

    fun receiveTelemetry(frame: ByteArray): WifiTelemetry {
        val packet = receivePacket(frame)
        require(packet.type == WifiPacketType.TELEMETRY) { "Expected telemetry packet" }
        return WifiLinkProtocol.decodeTelemetry(packet.payload)
    }

    fun receivePacket(frame: ByteArray): WifiPacket {
        val key = checkNotNull(sessionKey) { "Session is not authenticated" }
        val currentChallenge = checkNotNull(challenge)
        val packet = WifiLinkProtocol.decodePacket(
            key, clientId, currentChallenge.sessionId, frame, lastInboundSequence,
        )
        lastInboundSequence = packet.sequence
        return packet
    }

    private fun encode(type: WifiPacketType, payload: ByteArray = byteArrayOf()): ByteArray {
        val key = checkNotNull(sessionKey) { "Session is not authenticated" }
        val currentChallenge = checkNotNull(challenge)
        val sequence = nextOutboundSequence
        nextOutboundSequence += 1u
        return WifiLinkProtocol.encodePacket(
            key, clientId, currentChallenge.sessionId, sequence, type, payload,
        )
    }

    override fun close() {
        passphrase.fill(0)
        pairingKey?.fill(0)
        pairingKey = null
        sessionKey?.fill(0)
        sessionKey = null
        challenge?.bootNonce?.fill(0)
        challenge?.serverNonce?.fill(0)
        response?.clientNonce?.fill(0)
        response?.clientProof?.fill(0)
        challenge = null
        response = null
        lastInboundSequence = null
        nextOutboundSequence = 1u
    }
}
