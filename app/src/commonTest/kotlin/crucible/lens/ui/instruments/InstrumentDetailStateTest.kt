package crucible.lens.ui.instruments

import kotlin.test.Test
import kotlin.test.assertEquals

class InstrumentDetailStateTest {

    @Test
    fun instrumentErrorsDistinguishNotFoundAndAccessFailures() {
        assertEquals("Instrument not found", instrumentLoadError(404))
        assertEquals("Sign in again to view this instrument", instrumentLoadError(401))
        assertEquals("You do not have permission to view this instrument", instrumentLoadError(403))
        assertEquals("Crucible is having trouble. Try again later.", instrumentLoadError(503))
    }

}
