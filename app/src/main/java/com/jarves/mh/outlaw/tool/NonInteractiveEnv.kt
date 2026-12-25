package com.jarves.mh.outlaw.tool

/**
 * 0.2.2 A3-12 (Guest's audit 3, n°12: « les commandes CLI interactives (npx, apt) bloquent en attendant un y/n faute de
 * CI=1 par défaut »): every command an agent runs — Outlaw's own shell tool and an engine's process — starts
 * non-interactive. Tools that honour these never stop on a question nobody can answer from the phone:
 * - CI=1: npm, npx, yarn, pnpm, create-* scaffolders, Gradle, Jest and most CLIs skip prompts and spinners;
 * - npm_config_yes=true: `npx <pkg>` installs without « Need to install the following packages… Ok to proceed? (y) »;
 * - DEBIAN_FRONTEND=noninteractive: apt and dpkg take the defaults instead of opening a dialog;
 * - PIP_NO_INPUT=1: pip never waits on a prompt.
 * The agent is still told to pass the yes flag itself (`apt-get install -y`, `npx --yes`), see [PROMPT_LINE].
 */
object NonInteractiveEnv {
    val VARS: Map<String, String> = linkedMapOf(
        "CI" to "1",
        "npm_config_yes" to "true",
        "DEBIAN_FRONTEND" to "noninteractive",
        "PIP_NO_INPUT" to "1",
    )

    /** The one line every agent prompt carries, in the same words, so no prompt says otherwise. */
    const val PROMPT_LINE: String =
        "Commands run with CI=1 (non-interactive): always pass the yes flag yourself (`apt-get install -y`, `npx --yes`)."
}
