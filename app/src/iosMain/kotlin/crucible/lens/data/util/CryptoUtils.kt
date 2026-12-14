package crucible.lens.data.util

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH

actual object PlatformCrypto {
    @OptIn(ExperimentalForeignApi::class)
    actual fun randomBytes(size: Int): ByteArray = ByteArray(size).also { bytes ->
        bytes.usePinned {
            check(platform.Security.SecRandomCopyBytes(platform.Security.kSecRandomDefault, size.toULong(), it.addressOf(0)) == platform.Security.errSecSuccess) {
                "Secure randomness is unavailable"
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun sha256Hex(bytes: ByteArray): String {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        bytes.usePinned { src ->
            digest.usePinned { dst ->
                CC_SHA256(src.addressOf(0).reinterpret<kotlinx.cinterop.UByteVar>(), bytes.size.toUInt(), dst.addressOf(0))
            }
        }
        return digest.joinToString("") { it.toString(16).padStart(2, '0') }
    }
}
