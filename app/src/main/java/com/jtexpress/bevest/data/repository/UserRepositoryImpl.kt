package com.jtexpress.bevest.data.repository

import com.google.firebase.Timestamp
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.jtexpress.bevest.data.firebase.FirebasePaths
import com.jtexpress.bevest.data.firebase.snapshots
import com.jtexpress.bevest.data.firebase.toAppError
import com.jtexpress.bevest.data.mapper.toUser
import com.jtexpress.bevest.domain.model.Subscription
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.domain.repository.UserRepository
import com.jtexpress.bevest.utils.AppError
import com.jtexpress.bevest.utils.Outcome
import com.jtexpress.bevest.utils.Validators
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.tasks.await
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserRepositoryImpl @Inject constructor(
    private val firestore: FirebaseFirestore,
    private val database: FirebaseDatabase,
) : UserRepository {

    private val users get() = firestore.collection(FirebasePaths.USERS)

    private companion object {
        const val RETRY_LIMIT = 6L
        const val RETRY_DELAY_MS = 1_000L
    }

    override fun observeUser(uid: String): Flow<Outcome<User>> =
        users.document(uid).snapshots()
            .map { snap ->
                if (snap.exists()) Outcome.Success(snap.toUser())
                else Outcome.Failure(AppError.NotFound("Your user profile was not found."))
            }
            // A brand-new sign-up races the profile write: the auth user exists (so this
            // stream starts) a beat before its /users doc is committed and before the
            // Firestore client's auth token refreshes. That can make the snapshot listener
            // error out (PERMISSION_DENIED) and, because the listener closes the flow on
            // any error, the session would stay wedged on "Can't load your profile".
            // Re-subscribe a few times with backoff so it recovers on its own.
            .retryWhen { cause, attempt ->
                if (cause is CancellationException) return@retryWhen false
                if (attempt < RETRY_LIMIT) { delay(RETRY_DELAY_MS); true } else false
            }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override suspend fun getUser(uid: String): Outcome<User> = try {
        val snap = users.document(uid).get().await()
        if (snap.exists()) Outcome.Success(snap.toUser())
        else Outcome.Failure(AppError.NotFound("Your user profile was not found."))
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun upsertUser(user: User): Outcome<Unit> = try {
        users.document(user.uid).set(
            mapOf(
                "firstName" to user.firstName,
                "lastName" to user.lastName,
                "email" to user.email,
                "phone" to Validators.formatPhoneWithCountryCode(user.phone),
                "role" to user.role.name,
                "contractorId" to user.contractorId,
                "siteId" to user.siteId,
                "active" to user.active,
            ),
        ).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun setActive(uid: String, active: Boolean): Outcome<Unit> = try {
        users.document(uid).update("active", active).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override fun observeSsos(contractorId: String): Flow<Outcome<List<User>>> =
        users.whereEqualTo("role", UserRole.SSO.name)
            .whereEqualTo("contractorId", contractorId)
            // The rules only let a contractor list /users with a bounded query.
            .limit(200)
            .snapshots()
            .map { qs -> Outcome.Success(qs.documents.map { it.toUser() }) as Outcome<List<User>> }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override fun observeContractors(): Flow<Outcome<List<User>>> =
        observeUsersByRole(UserRole.CONTRACTOR)

    override fun observeUsersByRole(role: UserRole): Flow<Outcome<List<User>>> =
        users.whereEqualTo("role", role.name)
            .snapshots()
            .map { qs -> Outcome.Success(qs.documents.map { it.toUser() }) as Outcome<List<User>> }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override fun observeAllUsers(): Flow<Outcome<List<User>>> =
        users.snapshots()
            .map { qs -> Outcome.Success(qs.documents.map { it.toUser() }) as Outcome<List<User>> }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override suspend fun updateProfile(
        uid: String,
        firstName: String,
        middleName: String,
        lastName: String,
        suffix: String,
        phone: String,
    ): Outcome<Unit> = try {
        users.document(uid).update(
            mapOf(
                "firstName" to firstName,
                "middleName" to middleName,
                "lastName" to lastName,
                "suffix" to suffix,
                "phone" to Validators.formatPhoneWithCountryCode(phone),
            ),
        ).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun updateSso(
        uid: String,
        firstName: String,
        lastName: String,
        phone: String,
        siteId: String?,
    ): Outcome<Unit> = try {
        users.document(uid).update(
            mapOf(
                "firstName" to firstName,
                "lastName" to lastName,
                "phone" to Validators.formatPhoneWithCountryCode(phone),
                "siteId" to siteId,
            ),
        ).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun updateUserDetails(
        uid: String,
        firstName: String,
        middleName: String,
        lastName: String,
        suffix: String,
        phone: String,
    ): Outcome<Unit> = try {
        users.document(uid).update(
            mapOf(
                "firstName" to firstName.trim(),
                "middleName" to middleName.trim(),
                "lastName" to lastName.trim(),
                "suffix" to suffix.trim(),
                "phone" to Validators.formatPhoneWithCountryCode(phone),
            ),
        ).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun deleteSsoWithWorkers(contractorId: String, ssoUid: String): Outcome<Int> = try {
        val sso = users.document(ssoUid).get().await()
        val ssoSite = sso.getString("siteId")?.takeIf { it.isNotBlank() }
        // Another active officer on the same site still looks after its workers, so a
        // site match alone only counts when this officer is the site's only one.
        val siteShared = ssoSite != null && users
            .whereEqualTo("contractorId", contractorId)
            .limit(200)
            .get().await().documents
            .any { it.id != ssoUid && it.getString("siteId") == ssoSite && it.getBoolean("active") != false }
        val workers = firestore.collection(FirebasePaths.WORKERS)
            .whereEqualTo("contractorId", contractorId)
            .get().await().documents
            .filter { w ->
                w.getString("createdBy") == ssoUid ||
                    w.getString("ssoId") == ssoUid ||
                    (!siteShared && ssoSite != null && w.getString("siteId") == ssoSite)
            }
        // The officer first: if the database refuses this, nothing else has changed yet.
        users.document(ssoUid).delete().await()
        workers.forEach { runCatching { removeWorker(it) } }
        Outcome.Success(workers.size)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    /** Frees the worker's vest and live data, then deletes the worker, as the web does. */
    private suspend fun removeWorker(worker: DocumentSnapshot) {
        val workerId = worker.id
        val vestId = worker.getString("assignedVestId")?.trim()?.takeIf { it.isNotEmpty() }
        if (vestId != null) {
            runCatching {
                firestore.collection(FirebasePaths.VESTS).document(vestId).update(
                    mapOf("assignedWorkerId" to null, "status" to "AVAILABLE", "openAssignmentId" to null),
                ).await()
            }
            runCatching { database.getReference("vestsLive/$vestId/assignedWorkerId").removeValue().await() }
            runCatching { database.getReference("vestToWorker/$vestId").removeValue().await() }
        }
        runCatching { database.getReference("workerToVest/$workerId").removeValue().await() }
        runCatching { database.getReference("liveReadings/$workerId").removeValue().await() }
        worker.reference.delete().await()
    }

    override suspend fun updateSubscription(uid: String, subscription: Subscription): Outcome<Unit> = try {
        // Same shape the web contractor portal writes, so either client can read it.
        users.document(uid).update(
            "subscription",
            mapOf(
                "planId" to subscription.planId,
                "planName" to subscription.planName,
                "billingCycle" to subscription.billingCycle.raw,
                "monthlyPrice" to subscription.monthlyPrice,
                "annualPrice" to subscription.annualPrice,
                "vestLimit" to subscription.vestLimit,
                "ssoLimit" to subscription.ssoLimit,
                "storageGb" to subscription.storageGb,
                "discountPercent" to subscription.discountPercent,
                "assignedAt" to subscription.assignedAt?.let { Timestamp(Date(it)) },
                "renewDate" to subscription.renewDate?.let { Timestamp(Date(it)) },
                "status" to subscription.status,
            ),
        ).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun addFcmToken(uid: String, token: String): Outcome<Unit> = try {
        users.document(uid)
            .set(mapOf("fcmTokens" to com.google.firebase.firestore.FieldValue.arrayUnion(token)),
                com.google.firebase.firestore.SetOptions.merge())
            .await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun clearMustChangePassword(uid: String): Outcome<Unit> = try {
        users.document(uid).update("mustChangePassword", false).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun removeFcmToken(uid: String, token: String): Outcome<Unit> = try {
        users.document(uid)
            .update("fcmTokens", com.google.firebase.firestore.FieldValue.arrayRemove(token))
            .await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }
}
