package com.jtexpress.bevest.data.repository

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.jtexpress.bevest.data.firebase.FirebasePaths
import com.jtexpress.bevest.data.firebase.toAppError
import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.domain.repository.AccountRepository
import com.jtexpress.bevest.utils.Outcome
import com.jtexpress.bevest.utils.Validators
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccountRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val firestore: FirebaseFirestore,
) : AccountRepository {

    override suspend fun createUser(
        email: String,
        tempPassword: String,
        firstName: String,
        middleName: String,
        lastName: String,
        suffix: String,
        phone: String,
        role: UserRole,
        contractorId: String?,
        siteId: String?,
        organizationFromUid: String?,
    ): Outcome<String> {
        // Read before creating anything, so a failure here leaves nothing half-made.
        val parent = organizationFromUid?.let { uid ->
            runCatching { firestore.collection(FirebasePaths.USERS).document(uid).get().await() }.getOrNull()
        }
        val organizationId = parent?.getString("organizationId")?.takeIf { it.isNotBlank() }
        val organizationName = (
            parent?.getString("organizationName")
                ?: parent?.getString("companyName")
                ?: parent?.getString("company")
            )?.takeIf { it.isNotBlank() }
        val name = "account-creator"
        val primary = FirebaseApp.getInstance()
        val options: FirebaseOptions = primary.options
        val secondary = try {
            FirebaseApp.getInstance(name)
        } catch (e: IllegalStateException) {
            FirebaseApp.initializeApp(context, options, name)
        }
        val secondaryAuth = FirebaseAuth.getInstance(secondary)
        var created: com.google.firebase.auth.FirebaseUser? = null
        return try {
            val result = secondaryAuth.createUserWithEmailAndPassword(email.trim(), tempPassword).await()
            created = result.user
            val uid = result.user?.uid ?: return Outcome.Failure(com.jtexpress.bevest.utils.AppError.Unknown())
            // A contractor's own uid is their contractorId (see firestore.rules).
            val resolvedContractorId =
                if (role == UserRole.CONTRACTOR) uid else contractorId
            firestore.collection(FirebasePaths.USERS).document(uid).set(
                mapOf(
                    "firstName" to firstName.trim(),
                    "middleName" to middleName.trim(),
                    "lastName" to lastName.trim(),
                    "suffix" to suffix.trim(),
                    "email" to email.trim(),
                    "phone" to Validators.formatPhoneWithCountryCode(phone),
                    "role" to role.name,
                    "contractorId" to resolvedContractorId,
                    "siteId" to siteId,
                    "organizationId" to organizationId,
                    "organizationName" to organizationName,
                    "company" to organizationName,
                    "companyName" to organizationName,
                    "createdByUid" to organizationFromUid,
                    "status" to "Active",
                    "createdAt" to java.util.Date(),
                    "active" to true,
                    // The temporary password was seen by whoever created the account.
                    "mustChangePassword" to true,
                ),
            ).await()
            secondaryAuth.signOut()
            Outcome.Success(uid)
        } catch (e: Exception) {
            // No profile means nobody can use the account, and the email stays taken, so
            // a retry would fail too: remove the half-made sign-in. The secondary app is
            // still signed in as the new user, which is allowed to delete itself.
            created?.let { user -> runCatching { user.delete().await() } }
            Outcome.Failure(e.toAppError())
        } finally {
            runCatching { secondary.delete() }
        }
    }
}
