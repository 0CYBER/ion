package com.freecyber.ion

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PowerOffProbeTest {
    @Test fun aGattLinkRulesOutPowerOffBeforeWheelVerification() = runBlocking {
        val state = MutableStateFlow(WheelState(phase = Phase.CONNECTING))
        val probe = async(start = CoroutineStart.UNDISPATCHED) { awaitPowerOffProbe(state) }
        assertFalse(probe.isCompleted)
        state.value = WheelState(phase = Phase.DISCOVERING)
        assertTrue(probe.await())
    }

    @Test fun aFailedAttemptDoesNotCountAsAnEstablishedConnection() = runBlocking {
        val state = MutableStateFlow(WheelState(phase = Phase.ERROR))
        val probe = async(start = CoroutineStart.UNDISPATCHED) { awaitPowerOffProbe(state) }
        assertFalse(probe.isCompleted)
        assertFalse(probe.await())
    }
}
