package com.jtexpress.bevest.domain.repository

import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.utils.Outcome
import kotlinx.coroutines.flow.Flow

interface UserRepository {
    fun observeUser(uid: String): Flow<Outcome<User>>

    suspend fun getUser(uid: String): Outcome<User>

    suspend fun upsertUser(user: User): Outcome<Unit>

    suspend fun setActive(uid: String, active: Boolean): Outcome<Unit>

    /** Site Safety Officers under a contractor. */
    fun observeSsos(contractorId: String): Flow<Outcome<List<User>>>

    /** All contractors (admin only). */
    fun observeContractors(): Flow<Outcome<List<User>>>

    fun observeUsersByRole(role: com.jtexpress.bevest.domain.model.UserRole): Flow<Outcome<List<User>>>

    /** Every account regardless of role (admin only). */
    fun observeAllUsers(): Flow<Outcome<List<User>>>

    suspend fun updateProfile(uid: String, firstName: String, middleName: String = "", lastName: String, suffix: String = "", phone: String): Outcome<Unit>

    /** A contractor editing one of their officers, including the site they monitor. */
    suspend fun updateSso(
        uid: String,
        firstName: String,
        lastName: String,
        phone: String,
        siteId: String?,
    ): Outcome<Unit>

    /** An admin editing an account's name and phone. The sign-in email is not changed. */
    suspend fun updateUserDetails(
        uid: String,
        firstName: String,
        middleName: String,
        lastName: String,
        suffix: String,
        phone: String,
    ): Outcome<Unit>

    /**
     * A contractor removing one of their officers for good: deletes the officer's
     * profile and the workers they look after, and frees those workers' vests.
     * Returns how many workers were removed.
     */
    suspend fun deleteSsoWithWorkers(contractorId: String, ssoUid: String): Outcome<Int>

    /** A contractor choosing or changing their own plan. */
    suspend fun updateSubscription(uid: String, subscription: com.jtexpress.bevest.domain.model.Subscription): Outcome<Unit>

    suspend fun addFcmToken(uid: String, token: String): Outcome<Unit>

    suspend fun removeFcmToken(uid: String, token: String): Outcome<Unit>

    /** The temporary password has been replaced. */
    suspend fun clearMustChangePassword(uid: String): Outcome<Unit>
}
