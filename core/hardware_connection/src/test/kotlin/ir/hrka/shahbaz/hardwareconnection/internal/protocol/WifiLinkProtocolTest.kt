package ir.hrka.shahbaz.hardwareconnection.internal.protocol

import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiLinkProtocolTest {
    private val deviceId = byteArrayOf(1, 2, 3, 4, 5, 6)
    private val bootNonce = ByteArray(16) { (it + 1).toByte() }
    private val serverNonce = ByteArray(16) { (it + 17).toByte() }
    private val clientNonce = ByteArray(16) { (it + 0xA0).toByte() }
    private val sessionId = 0x21222324u
    private val clientId = 42u
    private val passphrase = "flight-controller-wifi".encodeToByteArray()

    private val expectedPairingKey = hex(
        "cc 55 82 ec f3 c2 6f 5d 57 80 2c 68 ca f0 d6 4e " +
            "a5 4d b4 07 36 b0 2c f3 b3 9c 8f 96 fd da c8 e7",
    )
    private val expectedClientProof = hex(
        "bc fc f5 ec 5d 8d 0e 2f 54 6e 09 7a dc 2e 05 aa " +
            "c7 02 1b 41 97 e8 be 11 6f 6f 8c 07 63 9b b7 37",
    )
    private val expectedSessionKey = hex(
        "8f aa 92 42 57 3c 0a c5 49 ae 59 4d 5a 73 6f 62 " +
            "d2 4b e3 14 1d f3 8d c7 57 35 69 f5 f0 88 0b 62",
    )
    private val expectedServerProof = hex(
        "fc 3d b3 6c 70 b1 e4 2c d2 7f d8 46 ab d8 38 21 " +
            "47 4b 7d 3e 89 b1 d1 05 a9 2b 27 d5 ef 9b 4b 8c",
    )
    private val expectedStartControlPacket = hex(
        "53 48 01 05 00 00 00 2a 21 22 23 24 00 00 00 01 " +
            "00 00 9a 4e 5d 16 bf 9b 24 4c 77 0d 54 3e 7e 23 f7 78 4a 78",
    )

    private fun challenge() = WifiAuthChallenge(
        deviceId.copyOf(),
        bootNonce.copyOf(),
        serverNonce.copyOf(),
        sessionId,
    )

    @Test
    fun pairingKdfAndMutualHandshakeMatchFirmwareGoldenVectors() {
        val pairingKey = WifiLinkProtocol.derivePairingKey(passphrase, deviceId)
        assertArrayEquals(expectedPairingKey, pairingKey)

        val challenge = challenge()
        val challengeWire = WifiLinkProtocol.encodeChallenge(challenge)
        assertArrayEquals(
            hex(
                "53 48 01 01 01 02 03 04 05 06 01 02 03 04 05 06 " +
                    "07 08 09 0a 0b 0c 0d 0e 0f 10 11 12 13 14 15 16 " +
                    "17 18 19 1a 1b 1c 1d 1e 1f 20 21 22 23 24",
            ),
            challengeWire,
        )
        assertEquals(sessionId, WifiLinkProtocol.decodeChallenge(challengeWire).sessionId)

        val response = WifiLinkProtocol.buildClientResponse(
            pairingKey,
            challenge,
            clientId,
            clientNonce,
        )
        assertArrayEquals(expectedClientProof, response.clientProof)
        val responseWire = WifiLinkProtocol.encodeResponse(response)
        assertArrayEquals(
            hex(
                "53 48 01 02 00 00 00 2a a0 a1 a2 a3 a4 a5 a6 a7 " +
                    "a8 a9 aa ab ac ad ae af bc fc f5 ec 5d 8d 0e 2f " +
                    "54 6e 09 7a dc 2e 05 aa c7 02 1b 41 97 e8 be 11 " +
                    "6f 6f 8c 07 63 9b b7 37",
            ),
            responseWire,
        )

        val serverProofFrame = WifiLinkProtocol.encodeServerProof(
            sessionId,
            expectedServerProof,
        )
        val sessionKey = WifiLinkProtocol.verifyServerProof(
            pairingKey,
            challenge,
            response,
            serverProofFrame,
        )
        assertArrayEquals(expectedSessionKey, sessionKey)

        val tamperedProof = serverProofFrame.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.verifyServerProof(pairingKey, challenge, response, tamperedProof)
        }

        val wrongDevice = deviceId.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(
            WifiLinkProtocol.derivePairingKey(passphrase, wrongDevice)
                .contentEquals(pairingKey),
        )
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.derivePairingKey("short".encodeToByteArray(), deviceId)
        }
    }

    @Test
    fun packetBytesAuthenticationAndReplayRulesMatchFirmware() {
        assertEquals(0x29B1, WifiLinkProtocol.crc16CcittFalse("123456789".encodeToByteArray()))
        val pairingKey = WifiLinkProtocol.derivePairingKey(passphrase, deviceId)
        val response = WifiLinkProtocol.buildClientResponse(
            pairingKey, challenge(), clientId, clientNonce,
        )
        val sessionKey = WifiLinkProtocol.verifyServerProof(
            pairingKey,
            challenge(),
            response,
            WifiLinkProtocol.encodeServerProof(sessionId, expectedServerProof),
        )

        val start = WifiLinkProtocol.encodePacket(
            sessionKey, clientId, sessionId, 1u, WifiPacketType.START_CONTROL,
        )
        assertArrayEquals(expectedStartControlPacket, start)
        val decoded = WifiLinkProtocol.decodePacket(
            sessionKey, clientId, sessionId, start,
        )
        assertEquals(WifiPacketType.START_CONTROL, decoded.type)
        assertEquals(clientId, decoded.clientId)
        assertEquals(sessionId, decoded.sessionId)
        assertEquals(1u, decoded.sequence)
        assertTrue(decoded.payload.isEmpty())

        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodePacket(sessionKey, clientId, sessionId, start, 1u)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodePacket(sessionKey, 43u, sessionId, start)
        }
        val badCrc = start.copyOf().also {
            it[18] = (it[18].toInt() xor 1).toByte()
        }
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodePacket(sessionKey, clientId, sessionId, badCrc)
        }

        val tampered = start.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodePacket(sessionKey, clientId, sessionId, tampered)
        }
        val foreignClient = WifiLinkProtocol.encodePacket(
            sessionKey, 43u, sessionId, 2u, WifiPacketType.HEARTBEAT,
        )
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodePacket(sessionKey, clientId, sessionId, foreignClient)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodePacket(sessionKey, clientId, sessionId, start.copyOf(20))
        }
    }

    @Test
    fun sequenceComparisonHandlesUnsignedWrapAndRejectsHalfRangeAmbiguity() {
        assertTrue(WifiLinkProtocol.isSequenceNewer(1u, 0xFFFF_FFFEu))
        assertTrue(WifiLinkProtocol.isSequenceNewer(0x8000_0000u, 0x7FFF_FFFFu))
        assertFalse(WifiLinkProtocol.isSequenceNewer(0u, 0u))
        assertFalse(WifiLinkProtocol.isSequenceNewer(0x7FFF_FFFFu, 0x8000_0000u))
        assertFalse(WifiLinkProtocol.isSequenceNewer(0x8000_0000u, 0u))
    }

    @Test
    fun controlAndVehiclePayloadsUseBigEndianAndValidateRanges() {
        assertArrayEquals(
            hex("80 00 20 00 7f ff bf ff"),
            WifiLinkProtocol.encodeManualControl(-1.0F, 0.25F, 1.0F, 0.75F),
        )
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.encodeManualControl(0.0F, 0.0F, 0.0F, 1.01F)
        }
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.encodeManualControl(Float.NaN, 0.0F, 0.0F, 0.5F)
        }

        val payload = WifiLinkProtocol.encodeVehicleCommand(
            WifiVehicleCommand.TAKEOFF,
            floatArrayOf(1.25F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F),
        )
        assertEquals(29, payload.size)
        assertEquals(3, payload[0].toInt())
        assertEquals(1.25F, java.nio.ByteBuffer.wrap(payload, 1, 4)
            .order(java.nio.ByteOrder.BIG_ENDIAN).float, 0.0001F)
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.encodeVehicleCommand(
                WifiVehicleCommand.ARM,
                floatArrayOf(Float.POSITIVE_INFINITY, 0F, 0F, 0F, 0F, 0F, 0F),
            )
        }
    }

    @Test
    fun sessionHelperDoesNotSendControlBeforeServerAuthentication() {
        val deterministicRandom = object : SecureRandom() {
            private var next = 0xA0
            override fun nextBytes(bytes: ByteArray) {
                bytes.indices.forEach { index ->
                    bytes[index] = next.toByte()
                    next = (next + 1) and 0xFF
                }
            }
        }
        val session = WifiLinkSession(passphrase, clientId, deterministicRandom)
        try {
            assertThrows(IllegalStateException::class.java) { session.startControl() }
            val pairingKey = WifiLinkProtocol.derivePairingKey(passphrase, deviceId)
            val challengeFrame = WifiLinkProtocol.encodeChallenge(challenge())
            val responseFrame = session.respondToChallenge(challengeFrame)
            assertArrayEquals(
                WifiLinkProtocol.encodeResponse(
                    WifiLinkProtocol.buildClientResponse(
                        pairingKey, challenge(), clientId, clientNonce,
                    ),
                ),
                responseFrame,
            )
            session.acceptServerProof(
                WifiLinkProtocol.encodeServerProof(sessionId, expectedServerProof),
            )
            assertEquals(sessionId, session.sessionId)
            assertArrayEquals(expectedStartControlPacket, session.startControl())
            assertArrayEquals(
                WifiLinkProtocol.encodePacket(
                    expectedSessionKey, clientId, sessionId, 2u,
                    WifiPacketType.MANUAL_CONTROL,
                    hex("80 00 20 00 7f ff bf ff"),
                ),
                session.manualControl(-1.0F, 0.25F, 1.0F, 0.75F),
            )
        } finally {
            session.close()
        }
        assertEquals(null, session.sessionId)
    }

    @Test
    fun telemetryValidityFlagsAndUnknownQualityAreHandledSafely() {
        val payload = ByteBufferBuilder.telemetry(
            flags = 0x00FF,
            timestampUs = 123456L,
            altitudeMm = 12345,
            flightTimeSeconds = 42,
            rssi = -58,
            signalQuality = WifiSignalQuality.GOOD.wireValue,
            acceleration = intArrayOf(100, 200, 9800),
            gyro = intArrayOf(10, 20, 30),
            barometerAltitudeMm = 12300,
            distanceMm = 2500,
            temperatureCenti = 2450,
            humidityCenti = 4800,
        )
        val telemetry = WifiLinkProtocol.decodeTelemetry(payload)
        assertEquals(123456L, telemetry.timestampUs)
        assertEquals(12.345F, telemetry.altitudeMeters)
        assertEquals(42L, telemetry.flightTimeSeconds)
        assertEquals(-58, telemetry.rssiDbm)
        assertEquals(WifiSignalQuality.GOOD, telemetry.signalQuality)
        assertEquals(listOf(0.1F, 0.2F, 9.8F), telemetry.accelerationMetersPerSecondSquared)
        assertEquals(2.5F, telemetry.distanceMeters)
        assertEquals(24.5F, telemetry.temperatureCelsius)
        assertEquals(48.0F, telemetry.humidityPercent)

        val invalidLink = payload.copyOf().also {
            it[4] = 0xFB.toByte() // Clear the link-valid flag.
            it[22] = 0x7F // Ignored while link validity is clear.
        }
        assertEquals(null, WifiLinkProtocol.decodeTelemetry(invalidLink).signalQuality)
        assertThrows(IllegalArgumentException::class.java) {
            WifiLinkProtocol.decodeTelemetry(payload.copyOf(44))
        }
    }

    private fun hex(value: String): ByteArray =
        value.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()
}

private object ByteBufferBuilder {
    fun telemetry(
        flags: Int,
        timestampUs: Long,
        altitudeMm: Int,
        flightTimeSeconds: Int,
        rssi: Int,
        signalQuality: Int,
        acceleration: IntArray,
        gyro: IntArray,
        barometerAltitudeMm: Int,
        distanceMm: Int,
        temperatureCenti: Int,
        humidityCenti: Int,
    ): ByteArray = java.nio.ByteBuffer.allocate(45)
        .order(java.nio.ByteOrder.BIG_ENDIAN)
        .put('T'.code.toByte()).put('L'.code.toByte()).put(1)
        .putShort(flags.toShort()).putLong(timestampUs)
        .putInt(altitudeMm).putInt(flightTimeSeconds)
        .put(rssi.toByte()).put(signalQuality.toByte())
        .apply { acceleration.forEach { putShort(it.toShort()) } }
        .apply { gyro.forEach { putShort(it.toShort()) } }
        .putInt(barometerAltitudeMm).putShort(distanceMm.toShort())
        .putShort(temperatureCenti.toShort()).putShort(humidityCenti.toShort())
        .array()
}
