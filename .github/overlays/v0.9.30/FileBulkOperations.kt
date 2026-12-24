package com.nerdora.player

import android.content.Context
import android.os.Environment
import java.io.File

object FileBulkOperations {
    private fun trashRoot(): File =
        File(Environment.getExternalStorageDirectory(), ".NerdoraTrash")

    fun moveToTrash(context: Context, source: File): FileOperationResult {
        if (!source.exists()) return FileOperationResult(false, "O item não existe mais.")
        val trash = trashRoot()
        if (source.absolutePath.startsWith(trash.absolutePath)) {
            return FileOperationResult(false, "O item já está na Lixeira.")
        }
        if (!trash.exists() && !trash.mkdirs()) {
            return FileOperationResult(false, "Não foi possível criar a Lixeira do Nerdora.")
        }

        val original = source.absolutePath
        val wasDirectory = source.isDirectory
        val destination = uniqueDestination(trash, source.name, wasDirectory)
        // P0: registro antes de mover (destino já é conhecido), com
        // commit() síncrono. Se não gravar, nada é movido.
        if (!UniversalFilesStore.rememberTrash(context, destination.absolutePath, original)) {
            return FileOperationResult(false, "Não foi possível registrar o item na Lixeira; nada foi movido.")
        }
        if (!moveExact(source, destination)) {
            UniversalFilesStore.forgetTrash(context, destination.absolutePath)
            return FileOperationResult(false, "Não foi possível mover para a Lixeira.")
        }

        SystemStorageAuthority.onMovedToTrash(context, original, destination, wasDirectory)
        return FileOperationResult(true, "Movido fisicamente para a Lixeira do Nerdora.", destination)
    }

    fun moveToVault(context: Context, source: File): FileOperationResult {
        val oldPath = source.absolutePath
        val wasDirectory = source.isDirectory
        val result = PrivateVaultStore.hideFile(context, source)
        if (result.success) {
            SystemStorageAuthority.onMovedToVault(context, oldPath, wasDirectory)
        }
        return result
    }

    fun deletePermanently(context: Context, source: File): FileOperationResult =
        RealFileOperations.deletePermanently(context, source)

    private fun moveExact(source: File, destination: File): Boolean {
        if (source.renameTo(destination)) return true
        return runCatching {
            if (source.isDirectory) {
                // P0: erro de cópia lança (não copia pasta vazia em silêncio)
                // e a árvore é conferida antes de apagar a origem.
                source.copyRecursively(destination, overwrite = false) { _, error -> throw error }
                if (!verifyCopy(source, destination)) {
                    runCatching { destination.deleteRecursively() }
                    false
                } else {
                    runCatching { source.deleteRecursively() }
                    true
                }
            } else {
                val expected = source.length()
                source.copyTo(destination, overwrite = false)
                if (!destination.exists() || destination.length() != expected) {
                    runCatching { destination.delete() }
                    false
                } else {
                    runCatching { source.delete() }
                    true
                }
            }
        }.getOrElse {
            if (source.exists()) {
                runCatching {
                    if (destination.isDirectory) destination.deleteRecursively() else destination.delete()
                }
            }
            false
        }
    }

    /** P0: contagem de itens e total de bytes origem × destino. */
    private fun verifyCopy(source: File, destination: File): Boolean {
        if (!destination.exists()) return false
        if (!source.isDirectory) return destination.length() == source.length()
        val sourceStats = runCatching { treeStats(source) }.getOrNull() ?: return false
        val destinationStats = runCatching { treeStats(destination) }.getOrNull() ?: return false
        return sourceStats == destinationStats
    }

    private fun treeStats(root: File): Pair<Int, Long> {
        if (!root.isDirectory) return 1 to root.length().coerceAtLeast(0L)
        val children = root.listFiles()
            ?: throw IllegalStateException("Não foi possível ler o conteúdo de ${root.name}.")
        var items = 1
        var bytes = 0L
        children.forEach { child ->
            val (childItems, childBytes) = treeStats(child)
            items += childItems
            bytes += childBytes
        }
        return items to bytes
    }

    private fun uniqueDestination(parent: File, name: String, isDirectory: Boolean): File {
        var destination = File(parent, name)
        if (!destination.exists()) return destination
        val base = if (isDirectory) name else name.substringBeforeLast('.', name)
        val rawExt = if (isDirectory) "" else name.substringAfterLast('.', "")
        val ext = if (rawExt.isBlank() || rawExt == name) "" else ".$rawExt"
        var n = 2
        while (destination.exists()) {
            destination = File(parent, "$base ($n)$ext")
            n++
        }
        return destination
    }
}
