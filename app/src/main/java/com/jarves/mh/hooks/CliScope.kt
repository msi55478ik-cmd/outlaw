package com.jarves.mh.hooks

import org.json.JSONObject

/**
 * 0.2.5 ROOT STEER 6 — the project's scope (Omarchy confinement) for the command-line engines: set by the app's wiring,
 * read by [ApprovalPolicy.decide] for every hook request of a project. [outside] answers what a call reaches outside the
 * project's scope (a path, a host), or null when it stays inside or the project is not confined. Null = no scope set.
 */
object CliScope {
    @Volatile var outside: ((slug: String, tool: String, args: JSONObject, root: String) -> String?)? = null
}
