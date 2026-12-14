package com.cforge.ide.core

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Storage Access Framework (SAF) Importer & Exporter for CForge IDE.
 * Supports importing individual files, external folders (DocumentTree), and .zip archives,
 * as well as exporting the active project as a clean .zip archive anywhere on device storage.
 */
object ProjectIoManager {

    private fun queryDisplayName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Throwable) {}
        return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "imported_file.cpp"
    }

    suspend fun importFiles(context: Context, uris: List<Uri>, targetProjectDir: File): Result<List<File>> =
        withContext(Dispatchers.IO) {
            try {
                val imported = mutableListOf<File>()
                for (uri in uris) {
                    val rawName = queryDisplayName(context, uri)
                    val safeName = rawName.replace(Regex("""[/\\:*?"<>|]"""), "_").ifBlank { "file_${System.currentTimeMillis()}.cpp" }
                    val dest = File(targetProjectDir, safeName)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dest).use { output -> input.copyTo(output) }
                    } ?: continue
                    imported.add(dest)
                }
                if (imported.isEmpty()) Result.failure(RuntimeException("No readable files selected"))
                else Result.success(imported)
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun importZipProject(context: Context, zipUri: Uri, projectsRoot: File): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                val zipName = queryDisplayName(context, zipUri)
                val baseName = zipName.removeSuffix(".zip").replace(Regex("[^A-Za-z0-9_-]"), "_")
                    .ifBlank { "Imported_${System.currentTimeMillis() % 1000}" }
                var projDir = File(projectsRoot, baseName)
                if (projDir.exists()) projDir = File(projectsRoot, "${baseName}_${System.currentTimeMillis() % 1000}")
                projDir.mkdirs()

                val rootCanon = projDir.canonicalPath
                var count = 0
                context.contentResolver.openInputStream(zipUri)?.use { rawIn ->
                    ZipInputStream(rawIn).use { zis ->
                        var entry: ZipEntry? = zis.nextEntry
                        while (entry != null) {
                            val name = entry.name.replace('\\', '/').trimStart('/')
                            if (name.isNotEmpty() && !name.contains("..") && !name.startsWith("__MACOSX") && !name.startsWith(".git/")) {
                                val outFile = File(projDir, name)
                                if (outFile.canonicalPath.startsWith(rootCanon + File.separator)) {
                                    if (entry.isDirectory) {
                                        outFile.mkdirs()
                                    } else {
                                        outFile.parentFile?.mkdirs()
                                        FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                                        count++
                                    }
                                }
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                } ?: return@withContext Result.failure(RuntimeException("Cannot open zip stream"))

                // Flatten single top-level wrapper folder (common in GitHub zips)
                val topEntries = projDir.listFiles()?.toList().orEmpty()
                if (topEntries.size == 1 && topEntries[0].isDirectory) {
                    val inner = topEntries[0]
                    inner.listFiles()?.forEach { child ->
                        child.renameTo(File(projDir, child.name))
                    }
                    inner.delete()
                }

                if (count == 0) Result.failure(RuntimeException("Zip archive contains no files"))
                else Result.success(projDir)
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun importFolderProject(context: Context, treeUri: Uri, projectsRoot: File): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val folderLabel = rootDocId.substringAfterLast('/').substringAfterLast(':')
                    .replace(Regex("[^A-Za-z0-9_-]"), "_")
                    .ifBlank { "External_${System.currentTimeMillis() % 1000}" }
                var projDir = File(projectsRoot, folderLabel)
                if (projDir.exists()) projDir = File(projectsRoot, "${folderLabel}_${System.currentTimeMillis() % 1000}")
                projDir.mkdirs()

                var copiedCount = 0
                fun copyTree(parentDocId: String, targetDir: File, depth: Int) {
                    if (depth > 5) return
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                    val projection = arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    )
                    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                        while (cursor.moveToNext()) {
                            val docId = cursor.getString(0) ?: continue
                            val name = cursor.getString(1) ?: continue
                            val mime = cursor.getString(2) ?: ""
                            if (name.startsWith(".") || name == "build" || name == "cmake-build-debug") continue
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                val sub = File(targetDir, name).apply { mkdirs() }
                                copyTree(docId, sub, depth + 1)
                            } else {
                                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                                val dest = File(targetDir, name)
                                try {
                                    context.contentResolver.openInputStream(docUri)?.use { inp ->
                                        FileOutputStream(dest).use { out -> inp.copyTo(out) }
                                    }
                                    copiedCount++
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                }

                copyTree(rootDocId, projDir, 0)
                if (copiedCount == 0) {
                    projDir.deleteRecursively()
                    Result.failure(RuntimeException("Selected folder is empty or unreadable"))
                } else {
                    Result.success(projDir)
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    suspend fun exportProjectToZip(context: Context, projectDir: File, destZipUri: Uri): Result<Int> =
        withContext(Dispatchers.IO) {
            try {
                val rootCanon = projectDir.canonicalPath
                var fileCount = 0
                context.contentResolver.openOutputStream(destZipUri)?.use { rawOut ->
                    ZipOutputStream(rawOut).use { zos ->
                        projectDir.walkTopDown()
                            .onEnter { dir -> !dir.name.startsWith(".") }
                            .filter { it.isFile && !it.name.startsWith(".") && it.name != "compile_commands.json" }
                            .forEach { file ->
                                val rel = file.canonicalPath
                                    .removePrefix(rootCanon)
                                    .removePrefix(File.separator)
                                    .replace('\\', '/')
                                zos.putNextEntry(ZipEntry("${projectDir.name}/$rel"))
                                FileInputStream(file).use { fis -> fis.copyTo(zos) }
                                zos.closeEntry()
                                fileCount++
                            }
                    }
                } ?: return@withContext Result.failure(RuntimeException("Cannot write destination zip"))
                Result.success(fileCount)
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }
}
