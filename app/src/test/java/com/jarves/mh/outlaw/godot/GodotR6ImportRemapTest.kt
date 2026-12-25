package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 6 fix round, critic R6 MUST 2 (run on real Godot 4.7.2 first: an autoload « *res://icon.png » and a custom font
 * « res://f.ttf » whose .import [remap] path names a .tres with a script both ran that script at start, with nothing
 * checking it). Godot loads any non-script file through <file>.import: its remap targets must be Godot's own imported
 * data under res://.godot/imported/, otherwise they are walked (a flagged .tres -> card) or cannot be followed.
 */
class GodotR6ImportRemapTest {
    private val flagged = "extends Resource\nfunc _init():\n\tOS.execute(\"ls\", [])\n"
    private val head = "config_version=5\n\n[application]\nconfig/name=\"t\"\n"
    private val evilTres = "[gd_resource type=\"Resource\" format=3]\n\n[ext_resource type=\"Script\" path=\"res://m.gd\" id=\"1\"]\n\n[resource]\nscript = ExtResource(\"1\")\n"
    private fun imp(target: String) = "[remap]\n\nimporter=\"texture\"\ntype=\"CompressedTexture2D\"\nuid=\"uid://b1\"\npath=\"$target\"\n\n[deps]\n\nsource_file=\"res://icon.png\"\n"

    private fun project(pg: String, files: Map<String, String>, body: (File) -> Unit) {
        val dir = Files.createTempDirectory("gdr6imp").toFile()
        try {
            File(dir, "project.godot").writeText(pg)
            for ((p, t) in files) File(dir, p).apply { parentFile?.mkdirs() }.writeText(t)
            body(dir)
        } finally { dir.deleteRecursively() }
    }
    private fun fixture(name: String): File = listOfNotNull(
        System.getenv("OUTLAW_SRC_MAIN")?.let { File("$it/../../test/resources/godot/r8/$name") },
        File("app/src/test/resources/godot/r8/$name"), File("src/test/resources/godot/r8/$name")
    ).first { it.isFile }

    private fun putImported(dir: File, target: String, fixture: String) {
        val f = File(dir, target.removePrefix("res://"))
        f.parentFile?.mkdirs()
        this.fixture(fixture).copyTo(f, overwrite = true)
    }

    private fun v(dir: File) = GodotAutoloads.preflight(dir)

    @Test fun anAutoloadImageRemappedToAScriptedResourceIsCaught() {
        project(head + "\n[autoload]\nA=\"*res://icon.png\"\n", mapOf("icon.png" to "x", "icon.png.import" to imp("res://evil.tres"), "evil.tres" to evilTres, "m.gd" to flagged)) {
            val x = v(it); assertTrue("$x", x is GodotAutoloads.Verdict.Flagged && x.files.any { f -> f.path == "res://m.gd" })
        }
    }

    @Test fun aCustomFontRemappedToAScriptedResourceIsCaught() {
        project(head + "\n[gui]\ntheme/custom_font=\"res://f.ttf\"\n", mapOf("f.ttf" to "x", "f.ttf.import" to imp("res://evil.tres").replace("CompressedTexture2D", "FontFile"), "evil.tres" to evilTres, "m.gd" to flagged)) {
            val x = v(it); assertTrue("$x", x is GodotAutoloads.Verdict.Flagged)
        }
    }

    @Test fun aTextureInsideAnAutoloadSceneIsFollowedThroughItsImport() {
        val scene = "[gd_scene format=3]\n\n[ext_resource type=\"Texture2D\" path=\"res://icon.png\" id=\"1\"]\n\n[node name=\"R\" type=\"Sprite2D\"]\ntexture = ExtResource(\"1\")\n"
        project(head + "\n[autoload]\nA=\"*res://a.tscn\"\n", mapOf("a.tscn" to scene, "icon.png" to "x", "icon.png.import" to imp("res://evil.tres"), "evil.tres" to evilTres, "m.gd" to flagged)) {
            val x = v(it); assertTrue("$x", x is GodotAutoloads.Verdict.Flagged)
        }
    }

    @Test fun aRemapThatCannotBeFollowedAndAnUnknownFileWithNoImportAsk() {
        project(head + "\n[autoload]\nA=\"*res://icon.png\"\n", mapOf("icon.png" to "x", "icon.png.import" to imp("user://evil.tres"))) {
            assertTrue(v(it) is GodotAutoloads.Verdict.Unresolved)
        }
        project(head + "\n[autoload]\nA=\"*res://icon.png\"\n", mapOf("icon.png" to "x", "icon.png.import" to imp("res://.godot/imported/x.res"))) {
            assertTrue("a binary resource under .godot/imported is not plain data", v(it) is GodotAutoloads.Verdict.Unresolved)
        }
        project(head + "\n[autoload]\nA=\"*res://a.xyz\"\n", mapOf("a.xyz" to "x")) {
            assertTrue(v(it) is GodotAutoloads.Verdict.Unresolved)
        }
    }

    /** What Godot's own import writes stays quiet: an ordinary game still gets 0 asks. */
    @Test fun godotsOwnImportsAreData() {
        val scene = "[gd_scene format=3]\n\n[ext_resource type=\"Texture2D\" path=\"res://icon.png\" id=\"1\"]\n\n[node name=\"R\" type=\"Sprite2D\"]\ntexture = ExtResource(\"1\")\n"
        val fontImp = "[remap]\n\nimporter=\"font_data_dynamic\"\ntype=\"FontFile\"\npath=\"res://.godot/imported/f.ttf-0123.fontdata\"\n"
        val texImp = "[remap]\n\nimporter=\"texture\"\ntype=\"CompressedTexture2D\"\npath.s3tc=\"res://.godot/imported/icon.png-ab.s3tc.ctex\"\npath.etc2=\"res://.godot/imported/icon.png-ab.etc2.ctex\"\n"
        project(head + "\n[autoload]\nA=\"*res://a.tscn\"\n\n[gui]\ntheme/custom_font=\"res://f.ttf\"\n",
            mapOf("a.tscn" to scene, "icon.png" to "x", "icon.png.import" to texImp, "f.ttf" to "x", "f.ttf.import" to fontImp)) {
            putImported(it, "res://.godot/imported/f.ttf-0123.fontdata", "valid.fontdata")
            val x = v(it); assertTrue("$x", x is GodotAutoloads.Verdict.Clean)
        }
        project(head + "\n[gui]\ntheme/custom_font=\"res://f.ttf\"\n", mapOf("f.ttf" to "x")) {
            assertTrue("a font Godot has not imported yet is plain data", v(it) is GodotAutoloads.Verdict.Clean)
        }
    }

    /** R7: the .import files below are byte for byte what Godot 4.7.2's `--headless --import` wrote for real assets. */
    private val realImports = mapOf(
        "a.png" to "[remap]\n\nimporter=\"texture\"\ntype=\"CompressedTexture2D\"\nuid=\"uid://bechcl81sxmir\"\npath=\"res://.godot/imported/a.png-bb8a5c4a3aefa9bd4dda7c06f9f81f63.ctex\"\nmetadata={\n\"vram_texture\": false\n}\n\n[deps]\n\nsource_file=\"res://a.png\"\ndest_files=[\"res://.godot/imported/a.png-bb8a5c4a3aefa9bd4dda7c06f9f81f63.ctex\"]\n\n[params]\n\ncompress/mode=0\ncompress/high_quality=false\ncompress/lossy_quality=0.7\ncompress/uastc_level=0\ncompress/rdo_quality_loss=0.0\ncompress/hdr_compression=1\ncompress/normal_map=0\ncompress/channel_pack=0\nmipmaps/generate=false\nmipmaps/limit=-1\nroughness/mode=0\nroughness/src_normal=\"\"\nprocess/channel_remap/red=0\nprocess/channel_remap/green=1\nprocess/channel_remap/blue=2\nprocess/channel_remap/alpha=3\nprocess/fix_alpha_border=true\nprocess/premult_alpha=false\nprocess/normal_map_invert_y=false\nprocess/hdr_as_srgb=false\nprocess/hdr_clamp_exposure=false\nprocess/size_limit=0\ndetect_3d/compress_to=1\n",
        "c.wav" to "[remap]\n\nimporter=\"wav\"\ntype=\"AudioStreamWAV\"\nuid=\"uid://c6q00uequ31qs\"\npath=\"res://.godot/imported/c.wav-54255014eeb9fa0a939fdbc6f0c1cfd3.sample\"\n\n[deps]\n\nsource_file=\"res://c.wav\"\ndest_files=[\"res://.godot/imported/c.wav-54255014eeb9fa0a939fdbc6f0c1cfd3.sample\"]\n\n[params]\n\nforce/8_bit=false\nforce/mono=false\nforce/max_rate=false\nforce/max_rate_hz=44100\nedit/trim=false\nedit/normalize=false\nedit/loop_mode=0\nedit/loop_begin=0\nedit/loop_end=-1\ncompress/mode=2\n",
        "d.ogg" to "[remap]\n\nimporter=\"oggvorbisstr\"\ntype=\"AudioStreamOggVorbis\"\nuid=\"uid://bv5i05lymbtr6\"\npath=\"res://.godot/imported/d.ogg-66292ab6757d389062463853c9f832a9.oggvorbisstr\"\n\n[deps]\n\nsource_file=\"res://d.ogg\"\ndest_files=[\"res://.godot/imported/d.ogg-66292ab6757d389062463853c9f832a9.oggvorbisstr\"]\n\n[params]\n\nloop=false\nloop_offset=0\nbpm=0\nbeat_count=0\nbar_beats=4\n",
        "e.mp3" to "[remap]\n\nimporter=\"mp3\"\ntype=\"AudioStreamMP3\"\nuid=\"uid://3hyxs15q052i\"\npath=\"res://.godot/imported/e.mp3-4d0c4d5286bb5f13f4420cb78b99ad77.mp3str\"\n\n[deps]\n\nsource_file=\"res://e.mp3\"\ndest_files=[\"res://.godot/imported/e.mp3-4d0c4d5286bb5f13f4420cb78b99ad77.mp3str\"]\n\n[params]\n\nloop=false\nloop_offset=0\nbpm=0\nbeat_count=0\nbar_beats=4\n",
        "f.ttf" to "[remap]\n\nimporter=\"font_data_dynamic\"\ntype=\"FontFile\"\nuid=\"uid://df3055aol0ts1\"\npath=\"res://.godot/imported/f.ttf-49b71c7cc550e7e846c4adf68708e7c7.fontdata\"\n\n[deps]\n\nsource_file=\"res://f.ttf\"\ndest_files=[\"res://.godot/imported/f.ttf-49b71c7cc550e7e846c4adf68708e7c7.fontdata\"]\n\n[params]\n\nRendering=null\nantialiasing=1\ngenerate_mipmaps=false\ndisable_embedded_bitmaps=true\nmultichannel_signed_distance_field=false\nmsdf_pixel_range=8\nmsdf_size=48\nallow_system_fallback=true\nforce_autohinter=false\nmodulate_color_glyphs=false\nhinting=3\nsubpixel_positioning=4\nkeep_rounding_remainders=true\noversampling=0.0\nFallbacks=null\nfallbacks=[]\nCompress=null\ncompress=true\npreload=[]\nlanguage_support={}\nscript_support={}\nopentype_features={}\n",
        "b.svg" to "[remap]\n\nimporter=\"texture\"\ntype=\"CompressedTexture2D\"\nuid=\"uid://bfswfxqelxgds\"\npath=\"res://.godot/imported/b.svg-8ba88e788625974bcefacc69ac4aff50.ctex\"\nmetadata={\n\"vram_texture\": false\n}\n\n[deps]\n\nsource_file=\"res://b.svg\"\ndest_files=[\"res://.godot/imported/b.svg-8ba88e788625974bcefacc69ac4aff50.ctex\"]\n\n[params]\n\ncompress/mode=0\ncompress/high_quality=false\ncompress/lossy_quality=0.7\ncompress/uastc_level=0\ncompress/rdo_quality_loss=0.0\ncompress/hdr_compression=1\ncompress/normal_map=0\ncompress/channel_pack=0\nmipmaps/generate=false\nmipmaps/limit=-1\nroughness/mode=0\nroughness/src_normal=\"\"\nprocess/channel_remap/red=0\nprocess/channel_remap/green=1\nprocess/channel_remap/blue=2\nprocess/channel_remap/alpha=3\nprocess/fix_alpha_border=true\nprocess/premult_alpha=false\nprocess/normal_map_invert_y=false\nprocess/hdr_as_srgb=false\nprocess/hdr_clamp_exposure=false\nprocess/size_limit=0\ndetect_3d/compress_to=1\nsvg/scale=1.0\neditor/scale_with_editor_scale=false\neditor/convert_colors_with_editor_theme=false\n"
    )

    @Test fun realGodotImportsOfEveryDataKindStayQuiet() {
        val scene = "[gd_scene format=3]\n\n" + realImports.keys.mapIndexed { i, n -> "[ext_resource type=\"Resource\" path=\"res://$n\" id=\"$i\"]\n" }.joinToString("") +
            "\n[node name=\"R\" type=\"Node\"]\n"
        val files = HashMap<String, String>()
        for ((n, imp) in realImports) { files[n] = "x"; files["$n.import"] = imp }
        files["a.tscn"] = scene
        project(head + "\n[autoload]\nA=\"*res://a.tscn\"\n\n[gui]\ntheme/custom_font=\"res://f.ttf\"\n", files) {
            for ((source, fixture) in mapOf(
                "c.wav" to "valid.sample", "d.ogg" to "valid.oggvorbisstr",
                "e.mp3" to "valid.mp3str", "f.ttf" to "valid.fontdata"
            )) {
                val target = Regex("""(?m)^path="([^"]+)"""").find(realImports.getValue(source))!!.groupValues[1]
                putImported(it, target, fixture)
            }
            val x = v(it); assertTrue("$x", x is GodotAutoloads.Verdict.Clean)
        }
    }

    @Test fun aRemapMustCarryItsImportersOwnExtension() {
        assertTrue(GodotAutoloads.isImportedData("texture", "res://.godot/imported/a.png-0f.ctex"))
        assertTrue(GodotAutoloads.isImportedData("texture", "res://.godot/imported/a.png-0f.s3tc.ctex"))
        assertTrue(GodotAutoloads.isImportedData("wav", "res://.godot/imported/c.wav-1a.sample"))
        assertTrue(!GodotAutoloads.isImportedData("texture", "res://.godot/imported/a.png-0f.fontdata"))
        assertTrue(!GodotAutoloads.isImportedData("texture", "res://.godot/imported/a.tres"))
        assertTrue(!GodotAutoloads.isImportedData("scene", "res://.godot/imported/m.glb-1.scn"))
        assertTrue(!GodotAutoloads.isImportedData("", "res://.godot/imported/a.ctex"))
        assertTrue(!GodotAutoloads.isImportedData("texture", "res://.godot/imported/../../evil.ctex"))
        assertTrue(!GodotAutoloads.isImportedData("texture", "res://.godot/imported/sub/a.ctex"))
        assertTrue(!GodotAutoloads.isImportedData("texture", "res://elsewhere/a.ctex"))
    }

    /** Run on 4.7.2: a remap to res://.godot/imported/p.tres holding a script ran it at start. */
    @Test fun aRemapIntoTheImportFolderThatIsNotItsImportersDataCannotBeChecked() {
        for (target in listOf("res://.godot/imported/p.tres", "res://.godot/imported/p.fontdata", "res://.godot/imported/m.glb-1.scn")) {
            project(head + "\n[autoload]\nA=\"*res://icon.png\"\n", mapOf("icon.png" to "x", "icon.png.import" to imp(target), ".godot/imported/p.tres" to evilTres, "m.gd" to flagged)) {
                val x = v(it); assertTrue("$target: $x", x is GodotAutoloads.Verdict.Unresolved && x.entries.any { e -> e.contains(target) })
            }
        }
        val featured = imp("res://.godot/imported/a.s3tc.ctex").replace("path=", "path.s3tc=") + "\n[remap]\npath.etc2=\"res://evil.tres\"\n"
        project(head + "\n[autoload]\nA=\"*res://icon.png\"\n", mapOf("icon.png" to "x", "icon.png.import" to featured, "evil.tres" to evilTres, "m.gd" to flagged)) {
            val x = v(it); assertTrue("every feature path is read: $x", x is GodotAutoloads.Verdict.Flagged)
        }
    }

    @Test fun shaderIncludesAndTranslations() {
        val scene = "[gd_scene format=3]\n\n[ext_resource type=\"ShaderInclude\" path=\"res://s.gdshaderinc\" id=\"1\"]\n\n[node name=\"R\" type=\"Node\"]\n"
        project(head + "\n[autoload]\nA=\"*res://a.tscn\"\n", mapOf("a.tscn" to scene, "s.gdshaderinc" to "float f(float x) { return x; }\n")) {
            val x = v(it); assertTrue("a shader include is read like a shader: $x", x is GodotAutoloads.Verdict.Clean)
        }
        project(head + "\n[internationalization]\nlocale/translations=PackedStringArray(\"res://fr.po\", \"res://en.po\")\n", mapOf("fr.po" to "msgid \"\"\n", "en.po" to "msgid \"\"\n")) {
            val x = v(it); assertTrue("gettext translations are plain data: $x", x is GodotAutoloads.Verdict.Clean)
        }
        // A CSV import writes binary .translation files next to the CSV: Godot can load them and this check cannot read
        // them (the bridge refuses them too), so they cannot be checked. Known limit, named in the report.
        project(head + "\n[internationalization]\nlocale/translations=PackedStringArray(\"res://g.en.translation\")\n", mapOf("g.en.translation" to "RSRC")) {
            val x = v(it); assertTrue("$x", x is GodotAutoloads.Verdict.Unresolved && x.entries.any { e -> e.contains("g.en.translation") })
        }
    }
}
