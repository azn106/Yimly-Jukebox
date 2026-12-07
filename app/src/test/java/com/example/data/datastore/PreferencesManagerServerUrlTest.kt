package com.example.data.datastore

import org.junit.Assert.assertEquals
import org.junit.Test

class PreferencesManagerServerUrlTest {
    @Test
    fun newInstallUsesYimzoAsTheDefaultBackend() {
        assertEquals(
            "https://yimzo.robinhort.link",
            PreferencesManager.resolveSavedServerUrl(null)
        )
        assertEquals(
            "https://yimzo.robinhort.link",
            PreferencesManager.resolveSavedServerUrl("")
        )
    }

    @Test
    fun migratesTheOldYimlyDefaultToYimzo() {
        assertEquals(
            "https://yimzo.robinhort.link",
            PreferencesManager.resolveSavedServerUrl("https://yimly.robinhort.link/")
        )
    }

    @Test
    fun preservesUserConfiguredServerUrls() {
        assertEquals(
            "https://staging.example.test",
            PreferencesManager.resolveSavedServerUrl("https://staging.example.test")
        )
    }
}
