package com.jarves.mh.outlaw.provider

/**
 * MCPX-A (MCPX_PLAN §2): which Meta Model API ids are chat engines and which are shown. Contributor variants
 * (`*-contributor`: Meta trains on the person's content) are shown only when « Mode contributeur » is on and are
 * NEVER a default; image / voice / SAM ids are not chat engines.
 */
object MetaModels {
    const val DEFAULT = "muse-spark-1.3"

    fun isContributor(id: String): Boolean = id.endsWith("-contributor")
    fun isChatEngine(id: String): Boolean = id.startsWith("muse-spark") || id.startsWith("muse-wonder")

    fun visible(ids: List<String>, contributorMode: Boolean): List<String> =
        ids.filter { isChatEngine(it) && (contributorMode || !isContributor(it)) }.distinct()

    /** The default among what /v1/models listed: [DEFAULT] when listed, else the first standard chat engine. */
    fun defaultFrom(ids: List<String>): String =
        if (DEFAULT in ids) DEFAULT else ids.firstOrNull { isChatEngine(it) && !isContributor(it) } ?: DEFAULT
}
