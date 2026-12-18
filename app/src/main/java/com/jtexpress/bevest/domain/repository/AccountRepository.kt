package com.jtexpress.bevest.domain.repository

import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.utils.Outcome

/**
 * Creates authorized user accounts (Contractor creates SSOs, Admin creates Contractors).
 * For the prototype this uses a secondary Firebase app so the caller stays signed in.
 * A production build should move this to a Cloud Function with the Admin SDK.
 */
interface AccountRepository {
    suspend fun createUser(
        email: String,
        tempPassword: String,
        firstName: String,
        middleName: String = "",
        lastName: String,
        suffix: String = "",
        phone: String,
        role: UserRole,
        contractorId: String?,
        siteId: String?,
        /**
         * The account the new user belongs under (the Admin creating a Contractor, or the
         * Contractor creating an SSO). Its construction company is copied onto the new
         * account, as the web portal does, so company data stays separated.
         */
        organizationFromUid: String? = null,
    ): Outcome<String>
}
