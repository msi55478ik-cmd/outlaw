package com.jarves.mh.runtime

/** FL4 minor 6: what a Linux base must run before an upgrade commits, and the smoke test of each re-installed stack. */
internal object LinuxHealthChecks {
    fun commands(agyInstalled: Boolean, agySignedIn: Boolean, openCodeInstalled: Boolean): List<String> = buildList {
        add("true")
        add("git --version && node --version")
        if (agyInstalled) add("${RuntimeInstaller.AGY_GUEST_PATH} --version")
        // The carried sign-in must still be readable inside the new root (else agy asks to sign in again).
        if (agySignedIn) add("test -r ${RuntimeInstaller.AGY_TOKEN_GUEST_PATH} && test -s ${RuntimeInstaller.AGY_TOKEN_GUEST_PATH}")
        if (openCodeInstalled) add("${RuntimeInstaller.OPENCODE_GUEST_PATH} --version")
    }

    fun stackSmoke(stackName: String): String? = when (stackName) {
        "PYTHON" -> "python3 -V"
        "CPP" -> "cc --version"
        "PHP" -> "php -v"
        else -> null
    }
}
