package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.godot.GodotScriptRisk.Kind
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-2 fixer (critic r1 MUST-1 hardening + the steer's ask-list). The same inputs are run against the real bridge in
 * scripts/godot/test_bridge.py, so the card Outlaw shows and the bridge's own refusal agree.
 */
class GodotScanR2Test {
    private fun asks(kind: Kind, src: String) {
        val k = GodotScriptRisk.scan(src)
        assertTrue("expected $kind for <$src>, got $k", kind in k)
    }

    private fun auto(src: String) {
        val k = GodotScriptRisk.scan(src)
        assertTrue("expected no card for <$src>, got $k", k.isEmpty())
    }

    @Test fun lineContinuationDoesNotHideOsExecute() =
        asks(Kind.PROCESS, "extends Node\nstatic var _x = _go()\nstatic func _go():\n\tOS \\\n\t\t.execute(\"/bin/sh\", [])\n\treturn 1\n")

    @Test fun fullwidthLettersAreFoldedByNfkcAndAskAsUnicode() {
        asks(Kind.UNICODE, "extends Node\nfunc _ready():\n\tvar \uFF58 = 1\n")
        asks(Kind.PROCESS, "extends Node\nfunc _ready():\n\t\uFF2F\uFF33.execute(\"ls\", [])\n")
    }

    @Test fun zeroWidthInsideTheReceiverDoesNotHideIt() = asks(Kind.PROCESS, "func f():\n\tO\u200BS.execute(\"ls\", [])\n")

    @Test fun nonAsciiInStringsAndCommentsIsFine() =
        auto("extends Node\n# l’équipe — « test »\nfunc _ready():\n\tprint(\"Bonjour l’équipe « ok »\")\n")

    @Test fun theSteerAskList() {
        asks(Kind.PROCESS, "OS.execute(\"ls\", [])")
        asks(Kind.PROCESS, "OS.shell_open(\"https://x\")")
        asks(Kind.NETWORK, "var h = HTTPRequest.new()")
        asks(Kind.NETWORK, "var s := StreamPeerTCP.new()")
        asks(Kind.NETWORK, "var s := PacketPeerUDP.new()")
        asks(Kind.FILES, "var f = FileAccess.open(\"/etc/passwd\", FileAccess.READ)")
        asks(Kind.FILES, "var f = FileAccess.open(\"user://save.json\", FileAccess.WRITE)")
        asks(Kind.FILES, "var f = FileAccess.open(path, FileAccess.WRITE)")
        asks(Kind.FILES, "DirAccess.remove_absolute(\"/sdcard/x\")")
        asks(Kind.SYSTEM, "var h = OS.get_environment(\"HOME\")")
        asks(Kind.PROCESS, "OS.call(\"execute\", \"ls\", [])")
        asks(Kind.PROCESS, "OS.call(&\"execute\", \"ls\", [])")
        asks(Kind.NETWORK, "JavaScriptBridge.eval(\"1\")")
        asks(Kind.DYNAMIC, "var e = Expression.new()")
        asks(Kind.DYNAMIC, "var v = str2var(s)")
        asks(Kind.DYNAMIC, "var v = str_to_var(s)")
    }

    @Test fun osIsAnAllowlist() {
        asks(Kind.SYSTEM, "OS.set_environment(\"A\", \"b\")")
        asks(Kind.SYSTEM, "OS.read_string_from_stdin()")
        asks(Kind.SYSTEM, "var o = OS\no.execute(\"ls\", [])")
        auto("print(OS.get_name(), OS.get_ticks_msec(), OS.has_feature(\"web\"))")
        auto("print(\"Choose your OS\")")
    }

    @Test fun ordinaryGameCodeStaysAutomatic() = auto(
        "extends CharacterBody2D\n@export var speed := 300.0\nvar t: Tween\nfunc _ready():\n\tvar g = get_node(\"/root/Global\")\n" +
            "\tvar lvl = ResourceLoader.load(\"res://lvl.tscn\")\n\tvar f = FileAccess.open(\"res://levels/1.json\", FileAccess.READ)\n" +
            "\tt = create_tween()\n\tt.kill()\n\tcall_deferred(\"start\")\n\t\$Anim.play(\"kill\")\nfunc _physics_process(d):\n\tmove_and_slide()\n",
    )

    @Test fun aStringThatOpensButNeverClosesCannotHideCode() =
        asks(Kind.PROCESS, "var a = \"x\nOS.execute(\"ls\", [])\n")
}
