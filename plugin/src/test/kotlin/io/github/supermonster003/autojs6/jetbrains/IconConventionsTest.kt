package io.github.supermonster003.autojs6.jetbrains

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Script assertion for P0.7 (T24): icon sizes, names, dark variants and colors follow the JetBrains icon
 * guidelines (https://plugins.jetbrains.com/docs/intellij/icons.html, .../plugin-icon-file.html).
 */
class IconConventionsTest {

    private val resources = TextConventions.resourcesDir

    private class Svg(val file: File, val width: Int, val height: Int, val colors: Set<String>, val elements: Set<String>)

    private fun parse(file: File): Svg {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(file).documentElement
        assertEquals("Root element of $file", "svg", root.localName)
        val viewBox = root.getAttribute("viewBox").split(' ', ',').filter(String::isNotEmpty)
        val width = root.getAttribute("width")
        val height = root.getAttribute("height")
        assertTrue("$file: width and height must be unit-less integers", width.matches(Regex("\\d+")) && height.matches(Regex("\\d+")))
        assertEquals("$file: viewBox must match width and height", listOf("0", "0", width, height), viewBox)
        val colors = mutableSetOf<String>()
        val elements = mutableSetOf<String>()
        fun walk(element: Element) {
            elements += element.localName
            for (attribute in listOf("fill", "stroke")) {
                val value = element.getAttribute(attribute)
                if (value.isNotEmpty() && value != "none") colors += value.uppercase()
            }
            val children = element.childNodes
            for (index in 0 until children.length) (children.item(index) as? Element)?.let(::walk)
        }
        walk(root)
        return Svg(file, width.toInt(), height.toInt(), colors, elements)
    }

    private fun svgFiles(directory: String): List<File> =
        File(resources, directory).walkTopDown().filter { it.isFile && it.extension == "svg" }.sortedBy { it.path }.toList()

    private fun allIcons(): List<File> = svgFiles("META-INF") + svgFiles("icons") + svgFiles("expui")

    @Test
    fun pluginLogoIs40x40WithDarkVariantAndSmallFiles() {
        for (name in listOf("pluginIcon.svg", "pluginIcon_dark.svg")) {
            val svg = parse(File(resources, "META-INF/$name"))
            assertEquals("$name width", 40, svg.width)
            assertEquals("$name height", 40, svg.height)
            assertTrue("$name should stay below 3 kB", svg.file.length() < 3 * 1024)
        }
    }

    @Test
    fun everyIconHasADarkVariantOfTheSameSize() {
        val icons = allIcons()
        assertTrue("No icons found under $resources", icons.size >= 10)
        for (light in icons.filterNot { it.nameWithoutExtension.endsWith("_dark") }) {
            val dark = File(light.parentFile, light.nameWithoutExtension + "_dark.svg")
            assertTrue("Missing dark variant: $dark", dark.isFile)
            val a = parse(light)
            val b = parse(dark)
            assertEquals("Size of ${dark.name}", a.width to a.height, b.width to b.height)
        }
        for (dark in icons.filter { it.nameWithoutExtension.endsWith("_dark") }) {
            val light = File(dark.parentFile, dark.name.removeSuffix("_dark.svg") + ".svg")
            assertTrue("Dark variant without light icon: $dark", light.isFile)
        }
    }

    @Test
    fun sizesFollowTheGuidelines() {
        for (file in allIcons()) {
            val relative = file.relativeTo(resources).invariantSeparatorsPath
            val svg = parse(file)
            val expected = when {
                relative.startsWith("META-INF/") -> 40
                relative.startsWith("expui/") && file.name.contains("@20x20") -> 20
                relative.startsWith("expui/") -> 16
                file.name.startsWith("toolWindow") -> 13
                else -> 16
            }
            assertEquals("Width of $relative", expected, svg.width)
            assertEquals("Height of $relative", expected, svg.height)
            assertTrue("Names use lowerCamelCase: $relative", file.name.matches(Regex("[a-z][A-Za-z0-9]*(@20x20)?(_dark)?\\.svg")))
        }
    }

    @Test
    fun iconsAreMonochromeShapesWithGuidelineColors() {
        val classicToolWindow = mapOf(false to "#6E6E6E", true to "#AFB1B3")
        val newUi = mapOf(false to "#6C707E", true to "#CED0D6")
        val logo = mapOf(false to "#272727", true to "#D8D8D8")
        for (file in allIcons()) {
            val relative = file.relativeTo(resources).invariantSeparatorsPath
            val dark = file.nameWithoutExtension.endsWith("_dark")
            val svg = parse(file)
            assertEquals("$relative must use exactly one color", 1, svg.colors.size)
            val expected = when {
                relative.startsWith("META-INF/") -> logo
                relative.startsWith("icons/toolWindow") -> classicToolWindow
                else -> newUi
            }.getValue(dark)
            assertEquals("Color of $relative", setOf(expected), svg.colors)
            val forbidden = svg.elements intersect setOf("text", "image", "style", "use", "script", "foreignObject")
            assertTrue("$relative uses $forbidden", forbidden.isEmpty())
        }
    }

    /**
     * The platform (`IconMapLoader`, 2024.2 and later) joins every enclosing key of a mapping file into the resource path
     * of the new UI icon, from the top level on: `{"expui": {"autojs6": {"a.svg": ...}}}` is `expui/autojs6/a.svg`. A
     * wrapping key (an earlier `{"icons": {"expui": ...}}`) becomes a directory of the path, so the icon is not found and
     * the stripe button paints the platform's empty 1 x 1 image (E4 F18).
     */
    @Test
    fun newUiMappingPointsToExistingIcons() {
        val mapping = JsonParser.parseString(File(resources, "AutoJs6IconMappings.json").readText()).asJsonObject
        assertEquals("Top-level keys of the mapping (the first directory of the new UI icons)", setOf("expui"), mapping.keySet())
        val mapped = mutableListOf<String>()
        fun walk(prefix: String, node: JsonObject) {
            for ((key, value) in node.entrySet()) {
                if (value.isJsonObject) {
                    walk("$prefix$key/", value.asJsonObject)
                } else {
                    val newIcon = File(resources, "$prefix$key")
                    assertTrue("Mapped new UI icon is missing: $newIcon", newIcon.isFile)
                    assertTrue("New UI tool window icon needs a 20x20 variant: $newIcon",
                        !key.startsWith("toolWindow") || File(newIcon.parentFile, key.removeSuffix(".svg") + "@20x20.svg").isFile)
                    val oldIcon = File(resources, value.asString)
                    assertTrue("Mapping target is missing: $oldIcon", oldIcon.isFile)
                    mapped += "$prefix$key"
                }
            }
        }
        walk("", mapping)
        val unmapped = svgFiles("expui").map { it.relativeTo(resources).invariantSeparatorsPath }
            .filterNot { it.contains("@20x20") || it.endsWith("_dark.svg") }
            .filterNot { it in mapped }
        assertTrue("New UI icons without mapping: $unmapped", unmapped.isEmpty())
    }
}
