package io.github.cwripley1.chadhello.signin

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
    fun greetsByFirstNameWhenThereIsOne() {
        assertEquals("Sam", greetingName(" Sam ", "Sam Lee"))
        assertEquals("Sam Lee", greetingName(null, "Sam Lee"))
        assertEquals("Sam Lee", greetingName("  ", "Sam Lee"))
        assertEquals("there", greetingName(null, null))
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
