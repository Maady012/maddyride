package dev.tvsopen.ui.app

import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.IntentSender
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import dev.tvsopen.log.Log
import dev.tvsopen.prefs.RidePrefs
import java.util.Locale

/**
 * Companion Device Manager association for presence-based auto-connect
 * (Android 12+): ask Android to associate the vehicle, then to watch for it,
 * so a later ignition can start the service without the app being opened.
 *
 * Construct it as a field initializer of the activity: the constructor
 * registers the Activity Result launcher for the system association dialog,
 * which must happen before the activity is `STARTED`.
 */
internal class CompanionAssociation(private val activity: ComponentActivity) {

    private var pendingAddress: String? = null
    private var afterAssociation: (() -> Unit)? = null

    private val launcher =
        activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val address = pendingAddress
            pendingAddress = null
            if (result.resultCode == Activity.RESULT_OK && address != null) {
                prefs.companionAssociated = address
                startObserving(address)
            } else {
                // A cancelled dialog is a deliberate decline: record it both as
                // "" (not the lost association) and in companionAsked, so setUp
                // does not re-ask on every launch. Allow in More retries.
                if (address != null) {
                    prefs.companionAssociated = ""
                    prefs.companionAsked = prefs.companionAsked + address
                }
                Log.w(TAG, "vehicle association was not completed")
            }
            afterAssociation?.invoke()
            afterAssociation = null
        }

    private val prefs: RidePrefs get() = RidePrefs.load(activity)

    /** True when Android currently holds a companion association for [address]. */
    fun isAssociated(address: String?): Boolean {
        if (address.isNullOrBlank()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val cdm = activity.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            cdm.associations.any { it.equals(address, ignoreCase = true) }
        }.getOrDefault(false)
    }

    private fun startObserving(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val cdm = activity.getSystemService(CompanionDeviceManager::class.java) ?: return
        runCatching { cdm.startObservingDevicePresence(address) }
            .onSuccess {
                prefs.observedCompanion = address
                Log.i(TAG, "Android is watching for the vehicle")
            }
            .onFailure { Log.w(TAG, "could not watch for the vehicle: ${it.message}") }
    }

    /** Release presence observation, so Android no longer relaunches the service. */
    fun stopObserving() {
        val observed = prefs.observedCompanion ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                activity.getSystemService(CompanionDeviceManager::class.java)
                    ?.stopObservingDevicePresence(observed)
            }
        }
        prefs.observedCompanion = null
    }

    /**
     * Associate [address] (once) and watch for it, when auto-connect is on.
     *
     * [then] runs after the association settles, whatever the outcome.
     * [force] re-shows the system dialog even if it was declined before.
     */
    fun setUp(address: String, then: () -> Unit = {}, force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            then()
            return
        }
        val prefs = prefs
        if (!prefs.autoConnect) {
            then()
            return
        }
        val cdm = activity.getSystemService(CompanionDeviceManager::class.java)
        if (cdm == null) {
            Log.w(TAG, "no Companion Device Manager on this phone")
            then()
            return
        }
        if (isAssociated(address)) {
            prefs.companionAssociated = address
            startObserving(address)
            then()
            return
        }
        // The association used to exist and the system has since removed it
        // (app data cleared, revoked in system settings, device forgotten).
        // The "already asked" mark must not block re-requesting in that case:
        // without a live association Android never calls
        // VehiclePresenceService.onDeviceAppeared, so presence auto-connect is
        // silently dead while the switch still reads On.
        val associated = prefs.companionAssociated
        val legacyAsked = associated == null && address in prefs.companionAsked
        val associationLost = legacyAsked ||
            (!associated.isNullOrBlank() && associated.equals(address, ignoreCase = true))
        if (associationLost) {
            Log.i(TAG, "vehicle association for $address is gone; asking again")
            prefs.companionAssociated = null
            prefs.companionAsked = prefs.companionAsked - address
        }
        // The system dialog was already shown and declined. Do not nag on
        // every launch; toggling Auto-connect on in More deliberately
        // retries (force), and transient failures clear the asked mark.
        if (!force && !associationLost && address in prefs.companionAsked) {
            Log.i(TAG, "association already asked for $address; not repeating")
            then()
            return
        }
        prefs.companionAsked = prefs.companionAsked + address
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(
                ScanFilter.Builder().setDeviceAddress(address.uppercase(Locale.ROOT)).build(),
            )
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(true)
            .build()
        pendingAddress = address
        afterAssociation = then
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                launcher.launch(IntentSenderRequest.Builder(intentSender).build())
            }

            @Suppress("DEPRECATION")
            override fun onDeviceFound(intentSender: IntentSender) {
                launcher.launch(IntentSenderRequest.Builder(intentSender).build())
            }

            override fun onFailure(error: CharSequence?) {
                pendingAddress = null
                afterAssociation = null
                val declined = error?.toString()?.contains("reject", ignoreCase = true) == true
                if (declined) {
                    // Android reports a declined dialog as user_rejected. Treat
                    // it as a decision, not a transient failure: clearing the
                    // asked mark here made the prompt reappear on every launch.
                    prefs.companionAssociated = ""
                    prefs.companionAsked = prefs.companionAsked + address
                } else {
                    // Transient failure must not burn the one-shot ask forever.
                    prefs.companionAsked = prefs.companionAsked - address
                }
                Log.w(TAG, "vehicle association failed: $error")
                then()
            }
        }
        Log.i(TAG, "asking to associate the vehicle for auto-connect")
        runCatching { cdm.associate(request, callback, null) }
            .onFailure {
                pendingAddress = null
                afterAssociation = null
                prefs.companionAsked = prefs.companionAsked - address
                Log.w(TAG, "vehicle association refused: ${it.message}")
                then()
            }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
