package dev.clydevibe.ui

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/** Compare an already-loaded complete remote preview to an observed local counterpart. */
internal object RemoteLocalTextComparison {
    data class Result(val local: String, val remote: String, val localDigest: String, val remoteDigest: String,
                      val lines: RemoteEditLineReview.Review)

    fun compare(root: File, segments: List<String>, preview: RemoteReadBrowser.Preview): Result {
        require(RemoteArtifactTransfer.projectCurrent(root) && RemoteTextEdit.editable(segments, preview))
        val file = segments.fold(root) { current, part -> File(current, part) }
        require(file.canonicalFile == file.absoluteFile && file.path.startsWith(root.path + File.separator))
        val p = file.toPath()
        fun info() = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        val before = info()
        require(before.isRegularFile && before.size() in 0..RemoteTextEdit.MAX_BYTES.toLong())
        val bytes = Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS).use { input ->
            val data = ByteArray(RemoteTextEdit.MAX_BYTES + 1)
            var size = 0
            while (size < data.size) {
                val count = input.read(data, size, data.size - size)
                if (count < 0) break
                require(count > 0)
                size += count
            }
            require(size.toLong() == before.size())
            data.copyOf(size)
        }
        val after = info()
        require(after.isRegularFile && after.size() == before.size() && before.fileKey() == after.fileKey() &&
            before.lastModifiedTime() == after.lastModifiedTime() && file.canonicalFile == file.absoluteFile &&
            RemoteArtifactTransfer.projectCurrent(root))
        val local = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        return Result(local, preview.text, RemoteTextEdit.digest(local), RemoteTextEdit.digest(preview.text),
            RemoteEditLineReview.compare(local, preview.text))
    }
}
