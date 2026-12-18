package com.jtexpress.bevest.ui.admin

import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.domain.model.Vest
import org.junit.Assert.assertEquals
import org.junit.Test

/** An admin sees the same accounts and vests on mobile as on the web portal. */
class AdminScopeTest {

    private val admin = User(uid = "admin", role = UserRole.ADMIN, organizationId = "ORG-1")
    private val users = listOf(
        admin,
        User(uid = "c1", role = UserRole.CONTRACTOR, organizationId = "ORG-1"),
        User(uid = "s1", role = UserRole.SSO, organizationId = "ORG-1"),
        User(uid = "c2", role = UserRole.CONTRACTOR, organizationId = "ORG-2"),
        User(uid = "a2", role = UserRole.ADMIN, organizationId = "ORG-1"),
    )

    @Test
    fun `only contractors and SSOs in the admin's company, never the admin themselves`() {
        assertEquals(listOf("c1", "s1"), manageableUsers(users, "admin").map { it.uid })
    }

    @Test
    fun `an admin without a company sees contractors and SSOs from every company`() {
        val noOrg = users.map { if (it.uid == "admin") it.copy(organizationId = null) else it }
        assertEquals(listOf("c1", "s1", "c2"), manageableUsers(noOrg, "admin").map { it.uid })
    }

    @Test
    fun `vests are company ones that were claimed, never unclaimed stock`() {
        val vests = listOf(
            Vest(vestId = "V2", inCompanyDirectory = true, organizationId = "ORG-1"),
            Vest(vestId = "V1", inCompanyDirectory = true, organizationId = "ORG-1"),
            Vest(vestId = "V3", inCompanyDirectory = false, organizationId = "ORG-1"),
            Vest(vestId = "V4", inCompanyDirectory = true, organizationId = "ORG-2"),
        )
        assertEquals(listOf("V1", "V2"), companyVests(vests, "ORG-1").map { it.vestId })
    }

    @Test
    fun `new accounts from the admin form are contractors`() {
        assertEquals(UserRole.CONTRACTOR, AddUserState().role)
    }
}
