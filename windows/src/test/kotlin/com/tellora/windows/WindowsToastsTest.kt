package com.tellora.windows

import com.tellora.windows.core.PairingOffer
import com.tellora.windows.core.ProtocolInfo
import com.tellora.windows.platform.AumidRegistration
import com.tellora.windows.platform.ToastHost
import com.tellora.windows.platform.ToastXml
import com.tellora.windows.platform.WindowsIntegration
import org.w3c.dom.Element
import java.io.File
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The parts of Windows toasts and shell integration that don't need Windows. */
class WindowsToastsTest {

    private fun parse(xml: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream(Charsets.UTF_8)).documentElement

    @Test
    fun escapesXmlSpecialCharacters() {
        assertEquals("a &amp; b &lt;c&gt; &quot;d&quot; &apos;e&apos;", ToastXml.escape("a & b <c> \"d\" 'e'"))
        // Already-escaped text is escaped again, not passed through.
        assertEquals("&amp;amp;", ToastXml.escape("&amp;"))
    }

    @Test
    fun dropsCharactersXmlCannotHold() {
        assertEquals("ab\tc\nd", ToastXml.escape("a\u0000b\u0007\tc\nd\u001B"))
        // Emoji (surrogate pairs) survive; lone surrogates don't.
        assertEquals("hi 👋", ToastXml.escape("hi 👋"))
        assertEquals("xy", ToastXml.escape("x\uD83Dy\uDC4B"))
        assertEquals("Ünïcödé · 日本", ToastXml.escape("Ünïcödé · 日本"))
    }

    @Test
    fun buildsWellFormedToastGenericXml() {
        val title = "Alex <work> & \"friends\""
        val body = "Are we still on for 7? It's <b>important</b>\u0001"
        val xml = ToastXml.build(title, body, logo = "file:///C:/Users/A%20B/icon.png", launch = "tellora-pc:open")
        val toast = parse(xml)
        assertEquals("toast", toast.tagName)
        assertEquals("protocol", toast.getAttribute("activationType"))
        assertEquals("tellora-pc:open", toast.getAttribute("launch"))
        val binding = toast.getElementsByTagName("binding").item(0) as Element
        assertEquals("ToastGeneric", binding.getAttribute("template"))
        val image = toast.getElementsByTagName("image").item(0) as Element
        assertEquals("appLogoOverride", image.getAttribute("placement"))
        assertEquals("file:///C:/Users/A%20B/icon.png", image.getAttribute("src"))
        val texts = toast.getElementsByTagName("text")
        assertEquals(2, texts.length)
        assertEquals(title, texts.item(0).textContent)
        assertEquals("Are we still on for 7? It's <b>important</b>", texts.item(1).textContent)
    }

    @Test
    fun toastWithoutLogoLaunchOrBody() {
        val toast = parse(ToastXml.build("Only a title", " "))
        assertFalse(toast.hasAttribute("launch"))
        assertFalse(toast.hasAttribute("activationType"))
        assertEquals(0, toast.getElementsByTagName("image").length)
        assertEquals(1, toast.getElementsByTagName("text").length)
    }

    @Test
    fun fileUriHasThreeSlashes() {
        val uri = ToastXml.fileUri(File("/tmp/tellora icons/a.png"))
        assertTrue(uri.startsWith("file:///"), uri)
        assertTrue(uri.endsWith("/tellora%20icons/a.png"), uri)
    }

    @Test
    fun aumidRegistration() {
        assertEquals("Tellora", AumidRegistration.AUMID)
        assertEquals("Software\\Classes\\AppUserModelId\\Tellora", AumidRegistration.KEY_PATH)
        assertEquals(
            mapOf("DisplayName" to "Tellora", "IconUri" to "C:\\Users\\A\\AppData\\Roaming\\Tellora\\tellora.png"),
            AumidRegistration.values("C:\\Users\\A\\AppData\\Roaming\\Tellora\\tellora.png"),
        )
        assertEquals(mapOf("DisplayName" to "Tellora"), AumidRegistration.values(null))
    }

    @Test
    fun toastTagIsShortAndStable() {
        val tag = ToastHost.tag("0|com.whatsapp|1|null|10123")
        assertEquals(16, tag.length)
        assertEquals(tag, ToastHost.tag("0|com.whatsapp|1|null|10123"))
        assertTrue(tag != ToastHost.tag("battery-low"))
    }

    @Test
    fun hostScriptUsesTheRegisteredAumid() {
        assertTrue("CreateToastNotifier('Tellora')" in ToastHost.SCRIPT)
        assertTrue("ContentType = WindowsRuntime" in ToastHost.SCRIPT)
        assertTrue("[Console]::In.ReadLine()" in ToastHost.SCRIPT)
    }

    @Test
    fun unblockScriptQuotesThePath() {
        val script = WindowsIntegration.unblockScript("C:\\Users\\O'Brien\\Tellora")
        assertTrue("\$root = 'C:\\Users\\O''Brien\\Tellora'" in script, script)
        assertTrue("Get-ChildItem -LiteralPath \$root -Recurse -Force | Unblock-File" in script)
        assertTrue("Unblock-File -LiteralPath \$root" in script)
    }

    @Test
    fun toastClickCommandOpensTheApp() {
        assertEquals(
            "\"C:\\T\\runtime\\bin\\javaw.exe\" -jar \"C:\\T\\app\\Tellora.jar\" --open",
            WindowsIntegration.protocolCommand("C:\\T\\runtime\\bin\\javaw.exe", "C:\\T\\app\\Tellora.jar"),
        )
        assertNull(WindowsIntegration.registerToastProtocol(), "only the packaged app on Windows registers it")
    }

    @Test
    fun protocolPathSchemeAndPort() {
        assertEquals("/tellora", ProtocolInfo.PATH)
        assertEquals(8765, ProtocolInfo.PORT)
        val offer = PairingOffer(ByteArray(32) { it.toByte() }, "192.168.1.5", 8765, "PC-ID", "My PC", Long.MAX_VALUE)
        val uri = URI(offer.url)
        assertEquals("tellora", uri.scheme)
        assertEquals("pair", uri.host)
        assertTrue(offer.url.startsWith("tellora://pair?v=1&host=192.168.1.5&port=8765&"), offer.url)
    }
}
