package dev.pschmitt.nyetbox.data.schema

import dev.pschmitt.nyetbox.ui.common.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocumentTypePresentationTest {
    private fun present(type: String?) =
        documentTypePresentation(type)?.let { it.key to it.label.text() }

    @Test
    fun knownPurchaseOrderVariantsUseTheReadableLabel() {
        val expected = "purchaseorder" to "Purchase order"

        assertEquals(expected, present("purchaseorder"))
        assertEquals(expected, present("Purchaseorder"))
        assertEquals(expected, present("purchase-order"))
        assertEquals(expected, present("Purchase Order"))
    }

    @Test
    fun camelCaseAndUnknownTypesRemainReadable() {
        assertEquals("warrantycard" to "Warranty card", present("warrantyCard"))
        assertEquals("other" to "Other", present("other"))
    }

    @Test
    fun blankTypesAreIgnored() {
        assertNull(documentTypePresentation(null))
        assertNull(documentTypePresentation("  "))
    }
}
