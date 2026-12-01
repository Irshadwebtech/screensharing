package com.activityshare.remote.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FirebaseUrlTest {

    @Test
    fun normalizeFirebaseUrlHandlesSchemeAndTrailingSlashes() {
        assertEquals(
            "https://my-app-default-rtdb.firebaseio.com",
            TrustedDeviceStore.normalizeFirebaseUrl("https://my-app-default-rtdb.firebaseio.com/")
        )
        assertEquals(
            "https://my-app-default-rtdb.firebaseio.com",
            TrustedDeviceStore.normalizeFirebaseUrl("my-app-default-rtdb.firebaseio.com///")
        )
        assertEquals("", TrustedDeviceStore.normalizeFirebaseUrl("   "))
    }
}
