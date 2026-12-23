package com.example.myapplication

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleSignInTest {
    @Test
    fun showsTheEmailOnlyWhenThereIsNoName() {
        assertEquals("Sam Lee", accountName(" Sam Lee ", "sam@example.com"))
        assertEquals("sam@example.com", accountName(null, "sam@example.com"))
        assertEquals("sam@example.com", accountName("  ", "sam@example.com"))
    }

    @Test
    fun closingThePickerIsNotAProblem() {
        assertNull(signInProblem(GetCredentialCancellationException("activity is cancelled by the user.")))
    }

    @Test
    fun aRejectedBuildIsNotMistakenForCancelling() {
        assertNotNull(signInProblem(GetCredentialCancellationException("[16] Account reauth failed.")))
    }

    @Test
    fun explainsWhatToDo() {
        assertTrue(signInProblem(NoCredentialException())!!.contains("Add one"))
        assertTrue(signInProblem(GetCredentialProviderConfigurationException())!!.contains("Play services"))
        assertTrue(signInProblem(GetCredentialUnknownException())!!.contains("connection"))
    }
}
