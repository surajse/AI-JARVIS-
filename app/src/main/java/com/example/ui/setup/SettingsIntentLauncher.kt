package com.example.ui.setup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log

private const val TAG = "SettingsIntentLauncher"

sealed interface SettingsLaunchResult {
    data object OpenedPrimary : SettingsLaunchResult
    data object OpenedFallback : SettingsLaunchResult
    data class Failed(val userMessage: String) : SettingsLaunchResult
}

/**
 * Launches Android system settings screens safely with OEM fallback to App Info
 * (or top-level Settings when App Info itself fails) and structured warning logs.
 */
object SettingsIntentLauncher {
    fun launchSettingsSafely(
        context: Context,
        primaryIntent: Intent,
        label: String
    ): SettingsLaunchResult {
        val fallbackIntent = if (primaryIntent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            Intent(Settings.ACTION_SETTINGS)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }
        return launchWithFallback(
            label = label,
            startPrimary = { context.startActivity(primaryIntent) },
            startFallback = { context.startActivity(fallbackIntent) }
        )
    }

    internal fun launchWithFallback(
        label: String,
        startPrimary: () -> Unit,
        startFallback: () -> Unit,
        onFailureLog: (String, Throwable) -> Unit = { msg, e -> Log.w(TAG, msg, e) }
    ): SettingsLaunchResult = runCatching(startPrimary).fold(
        onSuccess = { SettingsLaunchResult.OpenedPrimary },
        onFailure = { primaryError ->
            onFailureLog("Primary settings screen unavailable for $label", primaryError)
            runCatching(startFallback).fold(
                onSuccess = { SettingsLaunchResult.OpenedFallback },
                onFailure = { fallbackError ->
                    onFailureLog("Fallback settings screen unavailable for $label", fallbackError)
                    SettingsLaunchResult.Failed(
                        "Could not open $label on this device. Open Settings → Apps → Jarvis manually."
                    )
                }
            )
        }
    )
}
