package com.example

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import com.example.ai.configureAppCheck
import com.example.network.ConnectionManager
import com.example.ui.navigation.PocketCloudApp
import org.json.JSONObject

class MainActivity : FragmentActivity() {

    private var nfcAdapter: NfcAdapter? = null
    private val incomingNfcPayload = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        handleNfcIntent(intent)

        setContent {
            PocketCloudApp(
                incomingNfcPayload = incomingNfcPayload.value,
                onConsumedNfcPayload = { incomingNfcPayload.value = null }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        val adapter = nfcAdapter ?: return
        if (!adapter.isEnabled) return
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        )
        val filter = IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            runCatching { addDataType(ConnectionManager.NFC_MIME_TYPE) }
        }
        runCatching {
            adapter.enableForegroundDispatch(this, pendingIntent, arrayOf(filter), null)
        }
    }

    override fun onPause() {
        super.onPause()
        runCatching { nfcAdapter?.disableForegroundDispatch(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNfcIntent(intent)
    }

    private fun handleNfcIntent(intent: Intent?) {
        val peer = ConnectionManager.parseNfcIntent(intent) ?: return
        val json = JSONObject().apply {
            put("serverCode", peer.serverCode)
            put("host", peer.host)
            put("port", peer.port)
        }.toString()
        incomingNfcPayload.value = json
    }
}
