package com.example.hoppie.features.profile

import com.example.hoppie.core.components.OfferedFile
import com.example.hoppie.data.local.ProfilePreferencesStore
import com.example.hoppie.features.receive.StoredFile
import com.example.hoppie.features.receive.reviewDuplicates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileBackendTest {

    @Test
    fun resolveSaveLocationSpecHandlesDefaultAndCustomFolders() {
        val defaultSpec = ProfilePreferencesStore.resolveSaveLocationSpec("Downloads/Hoppie")
        assertEquals("Downloads/Hoppie", defaultSpec.displayPath)
        assertEquals("Download/HOPPIE/", defaultSpec.mediaStoreRelativePath)
        assertFalse(defaultSpec.useDocumentsCollection)

        val customDownload = ProfilePreferencesStore.resolveSaveLocationSpec("Downloads/CS312/Lectures")
        assertEquals("Downloads/CS312/Lectures", customDownload.displayPath)
        assertEquals("Download/CS312/Lectures/", customDownload.mediaStoreRelativePath)
        assertFalse(customDownload.useDocumentsCollection)

        val customBare = ProfilePreferencesStore.resolveSaveLocationSpec("ClassFiles")
        assertEquals("Downloads/ClassFiles", customBare.displayPath)
        assertEquals("Download/ClassFiles/", customBare.mediaStoreRelativePath)
        assertFalse(customBare.useDocumentsCollection)

        val documentsFolder = ProfilePreferencesStore.resolveSaveLocationSpec("Documents/HoppieNotes")
        assertEquals("Documents/HoppieNotes", documentsFolder.displayPath)
        assertEquals("Documents/HoppieNotes/", documentsFolder.mediaStoreRelativePath)
        assertTrue(documentsFolder.useDocumentsCollection)
    }

    @Test
    fun duplicateReviewSkipAllSuppressesDuplicatesAndKeepsUniqueFiles() {
        val dupHash = "a".repeat(64)
        val uniqueHash = "b".repeat(64)
        val duplicateFile = OfferedFile("1", "Lecture1.pdf", 1024L, "application/pdf", dupHash)
        val uniqueFile = OfferedFile("2", "Notes.pdf", 2048L, "application/pdf", uniqueHash)
        val stored = listOf(StoredFile("Existing.pdf", 1024L, dupHash))

        val review = reviewDuplicates(listOf(duplicateFile, uniqueFile), stored)
        assertEquals(listOf(duplicateFile), review.remaining)

        val autoSkipped = review.skipAll()
        assertTrue(autoSkipped.remaining.isEmpty())
        assertEquals(mapOf("2" to "Notes.pdf"), autoSkipped.destinations(listOf(duplicateFile, uniqueFile)))
    }
}
