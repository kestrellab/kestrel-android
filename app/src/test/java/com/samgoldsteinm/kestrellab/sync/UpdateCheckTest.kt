package com.samgoldsteinm.kestrellab.sync

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun buildNumbersComeFromTheTag() {
        assertEquals(114, UpdateCheck.buildOf("v0.1.0-build114"))
        assertEquals(7, UpdateCheck.buildOf("v1.2.3-BUILD7"))
        assertNull("no build in it", UpdateCheck.buildOf("v0.1.0"))
        assertNull("not a number", UpdateCheck.buildOf("v0.1.0-buildx"))
        assertNull("nothing after it", UpdateCheck.buildOf("v0.1.0-build"))
        assertNull("zero", UpdateCheck.buildOf("v0.1.0-build0"))
        assertNull(UpdateCheck.buildOf(""))
    }

    @Test fun onlyANewerBuildIsOffered() {
        assertTrue(UpdateCheck.newer(115, 114))
        assertFalse("the same", UpdateCheck.newer(114, 114))
        assertFalse("older", UpdateCheck.newer(110, 114))
        assertFalse("a copy without a number", UpdateCheck.newer(115, null))
        assertFalse("a release without one", UpdateCheck.newer(null, 114))
    }

    @Test fun theDigestHasToBeTheOneListed() {
        val data = "Kestrel Lab".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(data)
        val hex = hash.joinToString("") { "%02x".format(it) }
        assertEquals(hex, UpdateCheck.digestOf("sha256:$hex"))
        assertEquals("upper case is read too", hex, UpdateCheck.digestOf("sha256:${hex.uppercase()}"))
        assertTrue(UpdateCheck.matches(hash, UpdateCheck.digestOf("sha256:$hex")))
        assertFalse("another file", UpdateCheck.matches(MessageDigest.getInstance("SHA-256").digest("other".toByteArray()), hex))
        assertFalse("none listed", UpdateCheck.matches(hash, UpdateCheck.digestOf(null)))
        assertNull("another kind", UpdateCheck.digestOf("sha1:${hex.take(40)}"))
        assertNull("too short", UpdateCheck.digestOf("sha256:${hex.dropLast(1)}"))
        assertNull("not hex", UpdateCheck.digestOf("sha256:${"z".repeat(64)}"))
    }

    @Test fun downloadsOnlyFromThisProjectsReleases() {
        assertTrue(UpdateCheck.allowed("https://github.com/kestrellab/kestrel-android/releases/download/v0.1.0-build114/KestrelLab.apk"))
        assertFalse(UpdateCheck.allowed("http://github.com/kestrellab/kestrel-android/releases/download/v0.1.0-build114/KestrelLab.apk"))
        assertFalse(UpdateCheck.allowed("https://github.com/someone/kestrel-android/releases/download/v1/KestrelLab.apk"))
        assertFalse(UpdateCheck.allowed("https://github.com/kestrellab/kestrel-android/releases/download/../../x/KestrelLab.apk"))
        assertFalse(UpdateCheck.allowed("https://github.com.example.org/kestrellab/kestrel-android/releases/download/v1/KestrelLab.apk"))
        assertFalse(UpdateCheck.allowed(null))
    }

    @Test fun readsGitHubsAnswer() {
        val hex = "12a0542b75acd122e8d95cdb6117b3615b06272eab5121c1fb5d6b91a819d941"
        val json = """{"tag_name":"v0.1.0-build114","name":"Kestrel Lab 0.1.0 (build 114)","html_url":"https://example",
            "assets":[{"name":"notes.txt","size":3},{"name":"KestrelLab.apk","size":288665194,"digest":"sha256:$hex",
            "browser_download_url":"https://github.com/kestrellab/kestrel-android/releases/download/v0.1.0-build114/KestrelLab.apk"}]}"""
        val release = UpdateCheck.release(json)!!
        assertEquals(114, release.build)
        assertEquals("Kestrel Lab 0.1.0 (build 114)", release.title)
        assertEquals(288665194L, release.size)
        assertEquals(hex, release.sha256)
        assertTrue(UpdateCheck.allowed(release.url))
        val bare = UpdateCheck.release("""{"tag_name":"v0.1.0-build120","assets":[{"name":"KestrelLab.apk","size":5}]}""")!!
        assertEquals("the tag stands in for a missing title", "v0.1.0-build120", bare.title)
        assertNull("no digest listed", bare.sha256)
        assertNull("no file", UpdateCheck.release("""{"tag_name":"v0.1.0-build121","assets":[]}""")!!.url)
        assertNull("a tag without a build", UpdateCheck.release("""{"tag_name":"v0.1.0","assets":[]}"""))
    }
}
