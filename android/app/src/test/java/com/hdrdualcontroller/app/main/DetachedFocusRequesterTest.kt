package com.hdrdualcontroller.app.main
import org.junit.Assert.*
import org.junit.Test
class DetachedFocusRequesterTest {
    @Test fun handlesOnlyDetachedRequester() {
        assertTrue(isDetachedFocusRequester(IllegalStateException("FocusRequester is not initialized.")))
        assertFalse(isDetachedFocusRequester(IllegalStateException("unrelated")))
    }
}
