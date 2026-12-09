// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Transient preview-only IDs; never log or serialize the identifiers. */
internal data class ImportedWatchIds(internal val values: Set<String> = emptySet()) {
    val size get() = values.size
    override fun toString() = "ImportedWatchIds(count=$size)"
}

/** Production keeps the fingerprint key wrapped by the app's Android Keystore.
 * Tests inject a separate key wrapper; there is no plaintext production fallback. */
internal interface ImportedWatchKeyCipher {
    fun seal(key: ByteArray): ByteArray
    fun open(envelope: ByteArray): ByteArray
}

internal object AndroidImportedWatchKeyCipher : ImportedWatchKeyCipher {
    private const val ALIAS = "streamtube.import-watch-index.v1"
    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun existingKey(store: KeyStore): SecretKey? = store.getKey(ALIAS, null) as? SecretKey

    @Synchronized
    override fun seal(key: ByteArray): ByteArray {
        require(key.size == 32)
        val store = keystore()
        val wrapper = existingKey(store) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapper)
        require(cipher.iv.size == 12)
        return cipher.iv + cipher.doFinal(key)
    }

    @Synchronized
    override fun open(envelope: ByteArray): ByteArray {
        require(envelope.size == 60)
        // Never recreate a missing wrapping key during a read.
        val wrapper = checkNotNull(existingKey(keystore()))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrapper, GCMParameterSpec(128, envelope.copyOfRange(0, 12)))
        return cipher.doFinal(envelope.copyOfRange(12, envelope.size)).also { require(it.size == 32) }
    }
}

/** All use is confined to the Library FIFO. A 128-bit keyed fingerprint gives
 * practical exact membership, not an anonymous history or a viewing count. */
internal class ImportedWatchIndex(key: ByteArray, private val fingerprints: Set<String>) {
    private val mac = Mac.getInstance("HmacSHA256").apply {
        require(key.size == 32)
        init(SecretKeySpec(key, "HmacSHA256"))
    }
    val size get() = fingerprints.size

    fun fingerprint(id: String): String {
        require(NetworkPolicy.validId(id))
        val digest = mac.doFinal(id.toByteArray(Charsets.US_ASCII))
        val hex = "0123456789abcdef"
        return buildString(32) {
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 255
                append(hex[b ushr 4])
                append(hex[b and 15])
            }
        }
    }

    fun contains(id: String): Boolean =
        NetworkPolicy.validId(id) && fingerprint(id) in fingerprints

    fun missing(ids: Set<String>): Set<String> = ids.asSequence()
        .filter(NetworkPolicy::validId).map(::fingerprint).filterNot { it in fingerprints }.toSet()
}

internal sealed interface ImportedWatchState {
    data object None : ImportedWatchState
    data object Unavailable : ImportedWatchState
    class Ready(val index: ImportedWatchIndex) : ImportedWatchState
}

internal fun LibraryDb.loadImportedWatchIndex(): ImportedWatchState {
    val fingerprints = rows("SELECT fingerprint FROM rec_import_watch") { it.getString(0) }.toSet()
    if (fingerprints.isEmpty()) return ImportedWatchState.None
    return try {
        require(fingerprints.size <= TAKEOUT_EVENT_LIMIT)
        val envelope = rows("SELECT envelope FROM rec_import_watch_key WHERE slot=1") { it.getBlob(0) }.single()
        val key = importedWatchKeyCipher.open(envelope)
        try { ImportedWatchState.Ready(ImportedWatchIndex(key, fingerprints)) }
        finally { key.fill(0) }
    } catch (_: Exception) {
        ImportedWatchState.Unavailable
    }
}

/** Called only inside the existing import transaction after explicit opt-in. */
internal fun LibraryDb.mergeImportedWatchIndex(ids: ImportedWatchIds) {
    if (ids.size == 0) return
    val index = when (val state = loadImportedWatchIndex()) {
        ImportedWatchState.Unavailable -> throw TakeoutException(TakeoutIssue.READ)
        is ImportedWatchState.Ready -> state.index
        ImportedWatchState.None -> {
            val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
            try {
                val envelope = importedWatchKeyCipher.seal(key)
                require(envelope.size == 60)
                execute("INSERT OR REPLACE INTO rec_import_watch_key(slot,envelope) VALUES(1,?)", envelope)
                ImportedWatchIndex(key, emptySet())
            } finally { key.fill(0) }
        }
    }
    val missing = index.missing(ids.values)
    if (index.size + missing.size > TAKEOUT_EVENT_LIMIT) throw TakeoutException(TakeoutIssue.LIMIT)
    for (fingerprint in missing) execute("INSERT OR IGNORE INTO rec_import_watch VALUES(?)", fingerprint)
}

internal fun LibraryDb.clearImportedWatchIndex() {
    execute("DELETE FROM rec_import_watch")
    execute("DELETE FROM rec_import_watch_key")
    // The Keystore wrapping key alone contains no watch data. Retaining it avoids
    // destroying access to an existing index if the SQLite transaction rolls back.
}
