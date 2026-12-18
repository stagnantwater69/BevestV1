package com.jtexpress.bevest.domain.repository

import com.jtexpress.bevest.domain.model.ProjectSite
import com.jtexpress.bevest.utils.Outcome
import kotlinx.coroutines.flow.Flow

/** What a contractor fills in for a project site, on the web or in the app. */
data class SiteDetails(
    val name: String,
    val address: String = "",
    /** yyyy-MM-dd, or blank. */
    val startDate: String = "",
    val durationMonths: Int? = null,
)

interface ProjectRepository {
    /** Active project sites belonging to a contractor. */
    fun observeProjects(contractorId: String): Flow<Outcome<List<ProjectSite>>>

    suspend fun getProject(projectId: String): Outcome<ProjectSite>

    /**
     * Creates `projects/{siteId}` for [contractorId], with an ID made from the name the
     * same way the web portal does (e.g. TOWER-A-7F3K2), under the contractor's
     * construction company. Returns the new site ID.
     */
    suspend fun createProject(contractorId: String, details: SiteDetails): Outcome<String>

    suspend fun updateProject(siteId: String, details: SiteDetails): Outcome<Unit>

    /**
     * Deletes a site and clears `siteId` on the contractor's officers and workers that
     * were on it, as the web portal does.
     */
    suspend fun deleteProject(siteId: String, contractorId: String): Outcome<Unit>
}
