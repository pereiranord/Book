package com.pereiranord.book.core.crypto

import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode

/** Argon2id (vencedor da Password Hashing Competition), resistente a GPU/ASIC por usar muita memória. */
class Argon2Hasher : PasswordHasher {
    private val argon2 by lazy { Argon2Kt() }

    override fun derive(secret: ByteArray, salt: ByteArray, params: KdfParams): ByteArray {
        val result = argon2.hash(
            mode = Argon2Mode.ARGON2_ID,
            password = secret,
            salt = salt,
            tCostInIterations = params.t,
            mCostInKibibyte = params.m,
            parallelism = params.p,
            hashLengthInBytes = 32,
        )
        return result.rawHashAsByteArray()
    }
}
