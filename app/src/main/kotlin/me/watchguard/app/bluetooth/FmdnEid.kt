package me.watchguard.app.bluetooth

import org.bouncycastle.jce.ECNamedCurveTable
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Find My Device Network (FMDN) Ephemeral Identifier computation.
 *
 * Per the public Fast Pair / FMDN spec
 * (https://developers.google.com/nearby/fast-pair/specifications/extensions/fmdn),
 * a provisioned tracker advertises a rotating EID under the Eddystone service UUID
 * 0xFEAA. The EID is the x-coordinate of the elliptic-curve point R = r·G where:
 *
 *   r' = AES-256-ECB(EIK, plaintext)        // 32-byte ciphertext
 *   r  = r' mod n                            // n = curve order
 *   R  = r·G                                 // G = curve generator
 *   EID = R.x                                // 20 or 32 bytes depending on curve
 *
 * The plaintext encodes the time bucket (1024-second rotation, K = 10):
 *   bytes 0..10  : 0xFF * 11
 *   byte  11     : K (= 10)
 *   bytes 12..15 : TS aligned to 1024-second bucket, 32-bit big-endian
 *   bytes 16..26 : 0x00 * 11
 *   byte  27     : K (= 10)
 *   bytes 28..31 : TS aligned, 32-bit big-endian
 *
 * Curve choice depends on how the tracker was provisioned:
 *   - "secp160r1" → 20-byte EID (legacy / small advertisement payload)
 *   - "secp256r1" → 32-byte EID (BLE 5 extended advertising)
 *
 * UGREEN FineTrack G is a recent BLE 5 device — default is secp256r1 unless we
 * observe otherwise.
 */
object FmdnEid {

    const val ROTATION_PERIOD_EXPONENT = 10
    const val ROTATION_PERIOD_SECONDS: Long = 1L shl ROTATION_PERIOD_EXPONENT // 1024

    const val CURVE_SECP160R1 = "secp160r1"
    const val CURVE_SECP256R1 = "secp256r1"

    /**
     * Compute the expected EID for the rotation bucket containing [unixTimeSeconds].
     *
     * @param eik 32-byte Ephemeral Identity Key obtained from the provisioned tracker.
     * @param unixTimeSeconds wall-clock time in seconds.
     * @param curveName one of [CURVE_SECP160R1] or [CURVE_SECP256R1].
     * @return EID bytes (20 for secp160r1, 32 for secp256r1).
     */
    fun computeEid(
        eik: ByteArray,
        unixTimeSeconds: Long,
        curveName: String = CURVE_SECP256R1,
    ): ByteArray {
        require(eik.size == 32) { "EIK must be 32 bytes, got ${eik.size}" }

        // Align time to 1024-second bucket — clear lowest K bits.
        val tsAligned = (unixTimeSeconds shr ROTATION_PERIOD_EXPONENT) shl ROTATION_PERIOD_EXPONENT
        val tsInt = tsAligned.toInt() // 32-bit truncation per spec

        val pt = ByteArray(32)
        for (i in 0..10) pt[i] = 0xFF.toByte()
        pt[11] = ROTATION_PERIOD_EXPONENT.toByte()
        pt[12] = (tsInt ushr 24).toByte()
        pt[13] = (tsInt ushr 16).toByte()
        pt[14] = (tsInt ushr 8).toByte()
        pt[15] = tsInt.toByte()
        // bytes 16..26 are already 0x00
        pt[27] = ROTATION_PERIOD_EXPONENT.toByte()
        pt[28] = (tsInt ushr 24).toByte()
        pt[29] = (tsInt ushr 16).toByte()
        pt[30] = (tsInt ushr 8).toByte()
        pt[31] = tsInt.toByte()

        // AES-256-ECB with the full 32-byte EIK as the key.
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(eik, "AES"))
        val rPrime = cipher.doFinal(pt) // 32 bytes (two AES blocks)

        val params = ECNamedCurveTable.getParameterSpec(curveName)
            ?: throw IllegalArgumentException("Unknown curve: $curveName")

        val r = BigInteger(1, rPrime).mod(params.n)
        val point = params.g.multiply(r).normalize()

        // BC's affineXCoord.encoded returns the field element as a fixed-width byte
        // array matching the curve size (20 bytes for secp160r1, 32 for secp256r1).
        return point.affineXCoord.encoded
    }

    /**
     * Check whether [advertisedEid] matches the expected EID for any rotation
     * bucket within [windowPeriods] of [nowSeconds]. A small window absorbs clock
     * drift between the tracker and the phone, plus the boundary case where the
     * tracker has just rotated.
     */
    fun matches(
        eik: ByteArray,
        advertisedEid: ByteArray,
        nowSeconds: Long,
        curveName: String = CURVE_SECP256R1,
        windowPeriods: Int = 1,
    ): Boolean {
        for (offset in -windowPeriods..windowPeriods) {
            val t = nowSeconds + offset.toLong() * ROTATION_PERIOD_SECONDS
            val expected = computeEid(eik, t, curveName)
            if (expected.contentEquals(advertisedEid)) return true
        }
        return false
    }

    /** Parse a 64-character hex string into a 32-byte EIK. */
    fun parseEikHex(hex: String): ByteArray {
        val clean = hex.replace(" ", "").replace(":", "").trim()
        require(clean.length == 64) { "EIK hex must be 64 characters (got ${clean.length})" }
        require(clean.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            "EIK hex contains non-hex characters"
        }
        return ByteArray(32) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
