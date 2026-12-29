package app.somna.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetPinTest {
    private val pending = WidgetPin(WidgetKind.TODAY, "request", setOf(7, 11))

    @Test fun acceptanceIsNotProofOfPlacement() {
        assertEquals(PinStatus.WAITING, pending.status)
        assertEquals(PinStatus.UNCONFIRMED, pending.checked(null).status)
        assertEquals(PinStatus.UNCONFIRMED, pending.checked(intArrayOf(11, 7)).status)
        assertEquals(PinStatus.UNCONFIRMED, pending.checked(intArrayOf(11, 0, -1)).status)
    }

    @Test fun aNewBindingCanReplaceAnExistingOneWithoutIncreasingTheCount() {
        val result = pending.checked(intArrayOf(7, 16))
        assertEquals(PinStatus.ADDED, result.status)
        assertEquals(PinStatus.UNCONFIRMED, result.checked(intArrayOf(7)).status)
    }

    @Test fun delayedBindingCanConfirmTheSameRequest() {
        val delayed = pending.checked(intArrayOf())
        assertEquals(PinStatus.ADDED, delayed.checked(intArrayOf(7, 11, 21)).status)
    }
}
