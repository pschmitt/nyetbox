package dev.pschmitt.nyetbox.scanner

import dev.pschmitt.nyetbox.qrsetup.QrConfigCodec
import dev.pschmitt.nyetbox.qrsetup.QrConfigEnvelope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetBoxUrlParserTest {

    @Test
    fun `parses device id from full url with trailing slash`() {
        assertEquals(
            NetBoxTarget.Device(393),
            NetBoxUrlParser.parse("https://netbox.example.com/dcim/devices/393/"),
        )
    }

    @Test
    fun `parses device id from url without trailing slash`() {
        assertEquals(
            NetBoxTarget.Device(393),
            NetBoxUrlParser.parse("https://netbox.example.com/dcim/devices/393"),
        )
    }

    @Test
    fun `parses bare numeric id as a device`() {
        assertEquals(NetBoxTarget.Device(393), NetBoxUrlParser.parse("393"))
    }

    @Test
    fun `parses a setup QR payload without treating it as a NetBox object`() {
        val payload =
            QrConfigCodec.encodePayload(
                QrConfigEnvelope(
                    createdAt = 1,
                    baseUrl = "https://netbox.example.test",
                    token = "nbt_key.secret",
                )
            )

        assertEquals(
            NetBoxTarget.Setup("https://netbox.example.test", "nbt_key.secret"),
            NetBoxUrlParser.parse(payload),
        )
    }

    @Test
    fun `parses an nyetbox device deep link`() {
        assertEquals(NetBoxTarget.Device(393), NetBoxUrlParser.parse("nyetbox://device/393"))
    }

    @Test
    fun `parses an encoded nyetbox device asset tag deep link`() {
        assertEquals(
            NetBoxTarget.DeviceAssetTag("#CZN-0001"),
            NetBoxUrlParser.parse("nyetbox://device/asset_tag/%23CZN-0001"),
        )
    }

    @Test
    fun `parses an unencoded fragment asset tag for convenient hand-authored links`() {
        assertEquals(
            NetBoxTarget.DeviceAssetTag("#CZN-0001"),
            NetBoxUrlParser.parse("nyetbox://device/asset_tag/#CZN-0001"),
        )
    }

    @Test
    fun `parses simple and api-style nyetbox object links`() {
        assertEquals(
            NetBoxTarget.Object("api/dcim/racks/", 12),
            NetBoxUrlParser.parse("nyetbox://rack/12"),
        )
        assertEquals(
            NetBoxTarget.Object("api/plugins/netbox_documents/documents/", 7),
            NetBoxUrlParser.parse("nyetbox://object/plugins/netbox_documents/documents/7"),
        )
    }

    @Test
    fun `trims surrounding whitespace`() {
        assertEquals(NetBoxTarget.Device(393), NetBoxUrlParser.parse("  393  \n"))
    }

    @Test
    fun `parses a non-device object url into its endpoint path and id`() {
        assertEquals(
            NetBoxTarget.Object("api/dcim/racks/", 12),
            NetBoxUrlParser.parse("https://netbox.example.com/dcim/racks/12/"),
        )
    }

    @Test
    fun `parses an ipam object url`() {
        assertEquals(
            NetBoxTarget.Object("api/ipam/prefixes/", 7),
            NetBoxUrlParser.parse("https://netbox.example.com/ipam/prefixes/7/"),
        )
    }

    @Test
    fun `returns null for unrelated text`() {
        assertNull(NetBoxUrlParser.parse("not a netbox url"))
    }

    @Test
    fun `recognizes a plain asset tag or serial number payload`() {
        assertEquals("CZN-0001", NetBoxUrlParser.parseDeviceCode(" CZN-0001\n"))
        assertEquals("#CZN-0001", NetBoxUrlParser.parseDeviceCode("#CZN-0001"))
        assertEquals("0012345678", NetBoxUrlParser.parseDeviceCode("0012345678"))
    }

    @Test
    fun `does not treat urls or other text as asset tags or serial numbers`() {
        assertNull(NetBoxUrlParser.parseDeviceCode("https://netbox.example.com/dcim/devices/393/"))
        assertNull(NetBoxUrlParser.parseDeviceCode("not a netbox url"))
        assertNull(NetBoxUrlParser.parseDeviceCode("WIFI:S:lab;T:WPA;P:secret;;"))
        assertNull(NetBoxUrlParser.parseDeviceCode(" "))
    }

    private val servers =
        listOf(
            KnownServer("a", "Prod", "https://netbox.example.com"),
            KnownServer("b", "Lab", "https://lab.example.org/netbox/"),
        )

    @Test
    fun `scan accepts url of the active server`() {
        assertEquals(
            ScanClassification.Target(NetBoxTarget.Device(5)),
            NetBoxUrlParser.classifyScan(
                "https://NetBox.Example.com/dcim/devices/5/",
                servers,
                "a",
            ),
        )
    }

    @Test
    fun `scan reports url of another configured server`() {
        assertEquals(
            ScanClassification.OtherServer(servers[1], NetBoxTarget.Device(5)),
            NetBoxUrlParser.classifyScan(
                "https://lab.example.org/netbox/dcim/devices/5/",
                servers,
                "a",
            ),
        )
    }

    @Test
    fun `scan rejects url of an unknown host`() {
        assertEquals(
            ScanClassification.UnknownServer("evil.example.net"),
            NetBoxUrlParser.classifyScan("https://evil.example.net/dcim/devices/5/", servers, "a"),
        )
    }

    @Test
    fun `scan does not host check when no servers are configured`() {
        assertEquals(
            ScanClassification.Target(NetBoxTarget.Device(5)),
            NetBoxUrlParser.classifyScan(
                "https://any.example.net/dcim/devices/5/",
                emptyList(),
                null,
            ),
        )
    }

    @Test
    fun `scan rejects bare integers but parse still accepts them`() {
        assertEquals(
            ScanClassification.NotRecognized,
            NetBoxUrlParser.classifyScan("393", servers, "a"),
        )
        assertEquals(NetBoxTarget.Device(393), NetBoxUrlParser.parse("393"))
    }

    @Test
    fun `scan accepts deep links and leaves plain asset tags to the asset tag path`() {
        assertEquals(
            ScanClassification.Target(NetBoxTarget.Device(393)),
            NetBoxUrlParser.classifyScan("nyetbox://device/393", servers, "a"),
        )
        assertEquals(
            ScanClassification.NotRecognized,
            NetBoxUrlParser.classifyScan("CZN-0001", servers, "a"),
        )
        assertEquals("CZN-0001", NetBoxUrlParser.parseDeviceCode("CZN-0001"))
    }
}
