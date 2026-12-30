package app.vivy.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec

/** Never use a project signing key, account, existing device ID or system credentials. */
internal object PeerIdentity {
    @Synchronized fun connect(socket:Socket,sender:Boolean):PeerLink {
        val alias="vivy.draft.ephemeral.v1"
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if(store.containsAlias(alias)) store.deleteEntry(alias)
        try {
            val pair=KeyPairGenerator.getInstance("EC","AndroidKeyStore").run {
                initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_NONE)
                    .build())
                generateKeyPair()
            }
            return PeerLink(socket,sender,pair.private,store.getCertificate(alias) as X509Certificate)
        } finally { store.deleteEntry(alias) }
    }
}
