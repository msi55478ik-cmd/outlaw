package com.jarves.mh.ui.projects

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.IOException
import java.io.InputStream

/** S2: one entry of a folder the person picked (Android's document tree), as the copy needs it. */
interface ImportNode {
    val name: String
    val isDirectory: Boolean
    fun children(): List<ImportNode>
    fun open(): InputStream
}

class FolderImportException(val reason: Reason, detail: String? = null) : IOException(detail ?: reason.name) {
    enum class Reason { EMPTY, TOO_LARGE, TOO_DEEP, UNREADABLE }
}

/** S2: copies a picked folder into the project's private workspace; names can never escape it. */
object FolderImport {
    const val MAX_BYTES: Long = 1L shl 30
    const val MAX_DEPTH = 40

    fun copyTree(root: ImportNode, destination: File, maxBytes: Long = MAX_BYTES): Long {
        val base = destination.apply { mkdirs() }.canonicalFile
        var total = 0L
        var files = 0
        fun walk(node: ImportNode, dir: File, depth: Int) {
            // S2b (RV-S2 SHOULD 4): never drop deeper content silently — refuse with a reason the person sees.
            if (depth > MAX_DEPTH) throw FolderImportException(FolderImportException.Reason.TOO_DEEP)
            val children = try { node.children() } catch (e: Exception) { throw FolderImportException(FolderImportException.Reason.UNREADABLE, e.message) }
            for (child in children) {
                val safe = safeName(child.name) ?: continue
                val target = File(dir, safe).canonicalFile
                if (!target.path.startsWith(base.path + File.separator)) continue
                if (child.isDirectory) {
                    target.mkdirs()
                    walk(child, target, depth + 1)
                } else {
                    val input = try { child.open() } catch (e: Exception) { throw FolderImportException(FolderImportException.Reason.UNREADABLE, e.message) }
                    input.use { stream ->
                        target.outputStream().use { out ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > maxBytes) throw FolderImportException(FolderImportException.Reason.TOO_LARGE)
                                out.write(buffer, 0, count)
                            }
                        }
                    }
                    files++
                }
            }
        }
        walk(root, base, 0)
        if (files == 0) throw FolderImportException(FolderImportException.Reason.EMPTY)
        return total
    }

    internal fun safeName(name: String): String? =
        name.takeIf { it.isNotBlank() && it != "." && it != ".." && '/' !in it && '\\' !in it && '\u0000' !in it }
}

/** A folder picked with Android's « Choisir un dossier » (OpenDocumentTree), read through the documents provider. */
class DocumentTreeNode private constructor(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
    private val documentId: String,
    override val name: String,
    override val isDirectory: Boolean,
) : ImportNode {
    override fun children(): List<ImportNode> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val result = mutableListOf<ImportNode>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val display = cursor.getString(1) ?: continue
                val dir = cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                result += DocumentTreeNode(resolver, treeUri, id, display, dir)
            }
        } ?: throw FolderImportException(FolderImportException.Reason.UNREADABLE)
        return result
    }

    override fun open(): InputStream =
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId))
            ?: throw FolderImportException(FolderImportException.Reason.UNREADABLE)

    companion object {
        fun root(resolver: ContentResolver, treeUri: Uri): DocumentTreeNode {
            val id = DocumentsContract.getTreeDocumentId(treeUri)
            var label = id.substringAfterLast(':').substringAfterLast('/')
            resolver.query(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0)?.let { n -> label = n } }
            return DocumentTreeNode(resolver, treeUri, id, label, true)
        }
    }
}
