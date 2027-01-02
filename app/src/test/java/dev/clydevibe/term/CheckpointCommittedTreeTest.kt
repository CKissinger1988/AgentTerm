package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CheckpointCommittedTreeTest {
    private val repo = "a".repeat(64)
    private val head = "b".repeat(40)
    private val oid = "c".repeat(40)
    private val snapshot = HandoffGitSnapshot(repo, head, 3, repo, repo, repo)
    private fun response(obj: JSONObject) = "CV_COMMITTED_TREE_1 $obj\n"
    private fun tree(path: String = "src/a.kt", mode: String = "100644") = JSONObject()
        .put("repo", repo).put("head", head).put("total", 1)
        .put("entries", JSONArray().put(JSONObject().put("path", path).put("mode", mode).put("oid", oid)))

    @Test fun validatesIdentityPathsAndModes() {
        val parsed = CheckpointCommittedTree.tree(response(tree()), snapshot)!!
        assertTrue(parsed.entries.single().regular)
        assertFalse(CheckpointCommittedTree.tree(response(tree(mode = "120000")), snapshot)!!.entries.single().regular)
        assertNull(CheckpointCommittedTree.tree(response(tree("../escape")), snapshot))
        assertNull(CheckpointCommittedTree.tree(response(tree("a\nb")), snapshot))
        assertNull(CheckpointCommittedTree.tree(response(tree().put("repo", "d".repeat(64))), snapshot))
        assertNull(CheckpointCommittedTree.command(snapshot, "bad;command"))
        assertTrue(CheckpointCommittedTree.command(snapshot, oid)!!.endsWith(oid))
    }

    @Test fun textRequiresExactRegularBlobAndEscapesControls() {
        val entry = CheckpointCommittedTree.Entry("src/a.kt", "100644", oid)
        val raw = response(JSONObject().put("repo", repo).put("head", head).put("blob", oid)
            .put("text", "hello\n\u001b[31m"))
        val text = CheckpointCommittedTree.blob(raw, snapshot, entry)!!.text
        assertTrue(text.contains("\\u001b"))
        assertNull(CheckpointCommittedTree.blob(raw, snapshot, entry.copy(mode = "120000")))
        assertNull(CheckpointCommittedTree.blob(raw, snapshot, entry.copy(oid = "d".repeat(40))))
    }
}
