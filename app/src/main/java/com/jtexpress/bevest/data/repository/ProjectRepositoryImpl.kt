package com.jtexpress.bevest.data.repository

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.jtexpress.bevest.data.firebase.FirebasePaths
import com.jtexpress.bevest.data.firebase.snapshots
import com.jtexpress.bevest.data.firebase.toAppError
import com.jtexpress.bevest.data.mapper.toProjectSite
import com.jtexpress.bevest.domain.model.ProjectSite
import com.jtexpress.bevest.domain.repository.ProjectRepository
import com.jtexpress.bevest.domain.repository.SiteDetails
import com.jtexpress.bevest.utils.AppError
import com.jtexpress.bevest.utils.Outcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ProjectRepositoryImpl @Inject constructor(
    private val firestore: FirebaseFirestore,
) : ProjectRepository {

    private val projects get() = firestore.collection(FirebasePaths.PROJECTS)

    override fun observeProjects(contractorId: String): Flow<Outcome<List<ProjectSite>>> =
        projects
            .whereEqualTo("contractorId", contractorId)
            .snapshots()
            .map { qs ->
                Outcome.Success(
                    qs.documents
                        .map { it.toProjectSite() }
                        .filter { it.active }
                        .sortedBy { it.name.lowercase() },
                ) as Outcome<List<ProjectSite>>
            }
            .catch { emit(Outcome.Failure(it.toAppError())) }

    override suspend fun getProject(projectId: String): Outcome<ProjectSite> = try {
        val snap = projects.document(projectId).get().await()
        if (snap.exists()) Outcome.Success(snap.toProjectSite())
        else Outcome.Failure(AppError.NotFound("This project site no longer exists."))
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun createProject(contractorId: String, details: SiteDetails): Outcome<String> = try {
        val name = details.name.trim()
        if (name.isEmpty()) throw IllegalArgumentException("Enter a site name.")
        val contractor = runCatching {
            firestore.collection(FirebasePaths.USERS).document(contractorId).get().await()
        }.getOrNull()
        val organizationId = contractor?.getString("organizationId")?.takeIf { it.isNotBlank() }
        val organizationName = (contractor?.getString("organizationName") ?: contractor?.getString("companyName"))
            ?.takeIf { it.isNotBlank() }
        val siteId = siteIdFor(name, projects.document().id)
        val address = details.address.trim()
        projects.document(siteId).set(
            mapOf(
                "projectId" to siteId,
                "name" to name,
                "location" to address,
                "address" to address,
                "startDate" to details.startDate.trim().ifBlank { null },
                "durationMonths" to details.durationMonths,
                "contractorId" to contractorId,
                "organizationId" to organizationId,
                "organizationName" to organizationName,
                "active" to true,
                "createdAt" to Date(),
            ),
        ).await()
        Outcome.Success(siteId)
    } catch (e: IllegalArgumentException) {
        Outcome.Failure(AppError.Validation(e.message ?: "Enter a site name."))
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun updateProject(siteId: String, details: SiteDetails): Outcome<Unit> = try {
        val address = details.address.trim()
        projects.document(siteId).update(
            mapOf(
                "name" to details.name.trim(),
                "location" to address,
                "address" to address,
                "startDate" to details.startDate.trim().ifBlank { null },
                "durationMonths" to details.durationMonths,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    override suspend fun deleteProject(siteId: String, contractorId: String): Outcome<Unit> = try {
        // The site first: if the database refuses this, nobody has been unassigned yet.
        projects.document(siteId).delete().await()
        // Then nobody is left pointing at it. Best effort, like the web.
        val users = runCatching {
            firestore.collection(FirebasePaths.USERS)
                .whereEqualTo("contractorId", contractorId)
                .limit(200)
                .get().await().documents
        }.getOrDefault(emptyList())
        val workers = runCatching {
            firestore.collection(FirebasePaths.WORKERS)
                .whereEqualTo("contractorId", contractorId)
                .get().await().documents
        }.getOrDefault(emptyList())
        (users + workers)
            .filter { it.getString("siteId") == siteId }
            .forEach { doc -> runCatching { doc.reference.update("siteId", null).await() } }
        Outcome.Success(Unit)
    } catch (e: Exception) {
        Outcome.Failure(e.toAppError())
    }

    companion object {
        /**
         * The web's site ID format: the name in capitals with anything else turned into
         * dashes, cut to 16 characters, then 5 characters of a random document ID.
         */
        fun siteIdFor(name: String, randomId: String): String {
            val slug = name.uppercase()
                .replace(Regex("[^A-Z0-9]+"), "-")
                .trim('-')
                .take(16)
                .ifEmpty { "SITE" }
            return "$slug-${randomId.take(5).uppercase()}"
        }
    }
}
