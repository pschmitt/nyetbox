package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.PendingEditDao
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.data.db.dropIfClosed
import dev.pschmitt.nyetbox.data.db.staleOrNull
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.common.objectName
import dev.pschmitt.nyetbox.ui.common.objectType
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import retrofit2.HttpException
import timber.log.Timber

sealed interface EditSubmission {
    data object Updated : EditSubmission

    data object Queued : EditSubmission

    data object ConflictDetected : EditSubmission
}

sealed interface DeleteSubmission {
    data object Deleted : DeleteSubmission

    data object Queued : DeleteSubmission
}

sealed interface CreateSubmission {
    val objectJson: JsonObject

    data class Created(override val objectJson: JsonObject) : CreateSubmission

    data class Queued(override val objectJson: JsonObject) : CreateSubmission
}

data class ReconciledItem(
    val endpointPath: String,
    val id: Int,
    val display: String,
)

data class ReconciliationSummary(
    val created: List<ReconciledItem> = emptyList(),
    val edited: List<ReconciledItem> = emptyList(),
    val deleted: List<ReconciledItem> = emptyList(),
) {
    val total: Int
        get() = created.size + edited.size + deleted.size
}

data class PendingSyncResult(
    val reconciliation: ReconciliationSummary = ReconciliationSummary(),
    val retryableFailure: Throwable? = null,
)

class StaleConflictException(message: String) : Exception(message)

/**
 * Durable edit outbox and three-way conflict store for generic NetBox objects (NBC-32).
 *
 * Concurrency (NBC-461): every mutation of the outbox - UI submits, reverts, conflict resolution
 * and each upload step of [syncPending] - runs under one [outboxMutex], so a second edit made while
 * an upload is in flight is applied to the row after the upload finished (never lost to the
 * post-upload delete), and a revert cannot race a half-finished upload. [syncPending] takes the
 * lock per item and re-reads the row under it, so a row edited, reverted or deleted since the
 * initial snapshot is handled in its current state.
 */
@Singleton
class PendingEditRepository
@Inject
constructor(
    private val api: GenericNetBoxApi,
    private val pendingEditDao: PendingEditDao,
    private val genericObjectRepository: GenericObjectRepository,
    private val json: Json,
    private val syncIssueReporter: SyncIssueReporter,
    private val text: TextResolver,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    private val outboxMutex = Mutex()

    fun observeConflicts(): Flow<List<PendingEditEntity>> = pendingEditDao.observeConflicts()

    fun observeConflictCount(): Flow<Int> = pendingEditDao.observeConflictCount()

    fun observeQueuedMutations(): Flow<List<PendingEditEntity>> =
        pendingEditDao.observeQueuedMutations()

    /** Queued and server-rejected mutations, for the pending-changes screen (NBC-459). */
    fun observeQueuedAndRejected(): Flow<List<PendingEditEntity>> =
        pendingEditDao.observeQueuedAndRejected()

    fun observeQueuedMutationCount(): Flow<Int> = pendingEditDao.observeQueuedMutationCount()

    fun observeRejectedCount(): Flow<Int> = pendingEditDao.observeRejectedCount()

    /**
     * Whether any local create/edit/delete is still waiting to be uploaded - the sync freshness
     * short-circuit (NBC-427) must never skip a pass while this is true, since that's the only path
     * that uploads a queued mutation. A server-rejected row is deliberately not counted: it is
     * never retried, so it must not keep every pass from short-circuiting (NBC-459).
     */
    suspend fun hasQueuedMutations(pass: ActiveServerToken = serverGuard.capture()): Boolean =
        pass.dao(CacheDaos::pendingEditDao, pendingEditDao).getQueuedMutations().isNotEmpty()

    /**
     * Drops one local mutation and restores the last server-backed snapshot when it was an edit.
     * Also how the user discards a [PendingEditEntity.REJECTED] row.
     */
    suspend fun revertPending(edit: PendingEditEntity) = outboxMutex.withLock { revertLocked(edit) }

    suspend fun revertAllPending() = outboxMutex.withLock {
        pendingEditDao.getQueuedAndRejected().forEach { revertLocked(it) }
    }

    /**
     * Queues a change the server rejected once more, e.g. after a permission was fixed in NetBox
     * (NBC-507). Returns whether it was still there to retry.
     */
    suspend fun retryRejected(edit: PendingEditEntity): Boolean = outboxMutex.withLock {
        val current =
            pendingEditDao.get(edit.endpointPath, edit.id)?.takeIf {
                it.state == PendingEditEntity.REJECTED
            } ?: return@withLock false
        val queued = current.copy(state = current.originalKind, errorMessage = null)
        // The rejection brought the object back into view; hide it again while its delete waits.
        if (queued.state == PendingEditEntity.DELETE_QUEUED) {
            pendingEditDao.putPendingRemoveCache(queued)
        } else {
            pendingEditDao.upsert(queued)
        }
        true
    }

    private suspend fun revertLocked(edit: PendingEditEntity) {
        // Re-read: the row may have been completed or replaced since the caller saw it.
        val current = pendingEditDao.get(edit.endpointPath, edit.id) ?: return
        when (current.originalKind) {
            PendingEditEntity.CREATE_QUEUED ->
                pendingEditDao.dropPendingRemoveCache(current.endpointPath, current.id)
            PendingEditEntity.QUEUED,
            PendingEditEntity.DELETE_QUEUED -> {
                val base =
                    runCatching {
                            genericObjectRepository.localEntity(
                                current.endpointPath,
                                decode(current.baseJson),
                            )
                        }
                        .getOrNull()
                if (base != null) {
                    pendingEditDao.dropPendingAndCache(current.endpointPath, current.id, base)
                } else {
                    pendingEditDao.delete(current.endpointPath, current.id)
                }
            }
            else -> pendingEditDao.delete(current.endpointPath, current.id)
        }
    }

    /** Creates immediately when possible, or stores a local object and POST body in the outbox. */
    suspend fun submitCreate(
        endpointPath: String,
        body: JsonObject,
        offline: Boolean,
    ): Result<CreateSubmission> {
        // True once the POST may have reached the server without us seeing the response.
        var maybeReachedServer = false
        // NBC-489/NBC-493: a server switch while the request is in flight must not land this
        // server's result (or its queued outbox row) in the other server's cache: both go to the
        // database captured here.
        val server = serverGuard.capture()
        val pending = server.dao(CacheDaos::pendingEditDao, pendingEditDao)
        if (!offline) {
            try {
                val created = api.createObject(endpointPath, body, server.server)
                // The object exists server-side now: a cache failure must not turn into a failed
                // create that the user then retries into a duplicate.
                runCatching {
                        genericObjectRepository.cacheLocalObject(endpointPath, created, server)
                    }
                    .onFailure { if (it is CancellationException) throw it }
                return Result.success(CreateSubmission.Created(created))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ServerChangedIOException) {
                // The request was never sent to a server it was not issued for: do not queue it.
                return Result.failure(ActiveServerChangedException("create of $endpointPath"))
            } catch (_: IOException) {
                // A transient connectivity loss is exactly the same durable outbox case as
                // explicitly enabled offline mode. Keep the form result usable immediately.
                maybeReachedServer = true
            } catch (error: HttpException) {
                if (!isRetryableHttpStatus(error.code())) return Result.failure(error)
                // Treat a temporary server-side failure like a connectivity loss. The next
                // scheduled run will retry the durable POST.
                maybeReachedServer = true
            } catch (error: Exception) {
                return Result.failure(error)
            }
        }
        val queued =
            outboxMutex.withLock {
                dropIfClosed("queued create of $endpointPath") {
                    queueCreate(endpointPath, body, maybeReachedServer, pending)
                }
            }
                ?: return Result.failure(
                    ActiveServerChangedException("queued create of $endpointPath")
                )
        return Result.success(queued)
    }

    /** Checks the server version before PATCHing, or persists the edit when the network is down. */
    suspend fun submitEdit(
        endpointPath: String,
        id: Int,
        baseJson: String,
        patch: JsonObject,
    ): Result<EditSubmission> {
        val server = serverGuard.capture()
        return outboxMutex.withLock { submitEditLocked(endpointPath, id, baseJson, patch, server) }
    }

    private suspend fun submitEditLocked(
        endpointPath: String,
        id: Int,
        baseJson: String,
        patch: JsonObject,
        server: ActiveServerToken,
    ): Result<EditSubmission> {
        // Requests resolve their credentials when they are sent, so a switch before this point
        // would send this server's edit to the other one: refuse rather than send.
        serverGuard.staleOrNull(server.epoch, "edit of $endpointPath$id")?.let {
            return Result.failure(it)
        }
        val pending = server.dao(CacheDaos::pendingEditDao, pendingEditDao)
        val existing = pending.get(endpointPath, id)
        if (existing != null && existing.originalKind == PendingEditEntity.CREATE_QUEUED) {
            // Editing a not-yet-uploaded (or rejected) create just amends its POST body.
            val local = withDisplay(merge(decode(existing.localJson), patch))
            val body = merge(decode(existing.patchJson), patch)
            dropIfClosed("amended create of $endpointPath$id") {
                pending.putPendingAndCache(
                    existing.copy(
                        localJson = encode(local),
                        patchJson = encode(body),
                        state = PendingEditEntity.CREATE_QUEUED,
                        errorMessage = null,
                    ),
                    genericObjectRepository.localEntity(endpointPath, local),
                )
            } ?: return Result.failure(ActiveServerChangedException("edit of $endpointPath$id"))
            return Result.success(EditSubmission.Queued)
        }
        val effectiveBase = existing?.baseJson ?: baseJson
        val effectiveLocal = merge(decode(existing?.localJson ?: baseJson), patch)
        val effectivePatch = merge(decode(existing?.patchJson ?: "{}"), patch)
        val edit =
            PendingEditEntity(
                endpointPath = endpointPath,
                id = id,
                baseJson = effectiveBase,
                localJson = encode(effectiveLocal),
                patchJson = encode(effectivePatch),
                state = PendingEditEntity.QUEUED,
                serverJson = null,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
        val localEntity = genericObjectRepository.localEntity(endpointPath, effectiveLocal)

        var patchSent = false
        return try {
            val current = api.getObject("$endpointPath$id/", server.server)
            if (patchApplied(effectivePatch, current)) {
                // The server already holds these values (e.g. an earlier PATCH whose response was
                // lost): adopt its copy instead of re-patching or flagging a bogus conflict.
                dropIfClosed("cache of edited $endpointPath$id") {
                    pending.dropPendingAndCache(
                        endpointPath,
                        id,
                        genericObjectRepository.localEntity(endpointPath, current),
                    )
                }
                Result.success(EditSubmission.Updated)
            } else if (hasChanged(decode(effectiveBase), current)) {
                dropIfClosed("conflict of $endpointPath$id") {
                    pending.putPendingAndCache(
                        edit.copy(state = PendingEditEntity.CONFLICT, serverJson = encode(current)),
                        localEntity,
                    )
                } ?: return Result.failure(ActiveServerChangedException("edit of $endpointPath$id"))
                Result.success(EditSubmission.ConflictDetected)
            } else {
                patchSent = true
                val updated = api.patchObject("$endpointPath$id/", effectivePatch, server.server)
                // The PATCH landed on its server: the local copy goes to that server's own cache,
                // whichever server is active by now (NBC-493).
                dropIfClosed("cache of edited $endpointPath$id") {
                    pending.dropPendingAndCache(
                        endpointPath,
                        id,
                        genericObjectRepository.localEntity(endpointPath, updated),
                    )
                }
                Result.success(EditSubmission.Updated)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ServerChangedIOException) {
            Result.failure(ActiveServerChangedException("edit of $endpointPath$id"))
        } catch (_: IOException) {
            // The PATCH may have been applied with only its response lost: check the server
            // before queuing, so the queued edit is not later mistaken for a conflict.
            val applied =
                if (patchSent) fetchIfPatchApplied(endpointPath, id, effectivePatch, server.server)
                else null
            if (applied != null) {
                dropIfClosed("cache of edited $endpointPath$id") {
                    pending.dropPendingAndCache(
                        endpointPath,
                        id,
                        genericObjectRepository.localEntity(endpointPath, applied),
                    )
                }
                Result.success(EditSubmission.Updated)
            } else {
                queueEdit(edit, localEntity, pending)
            }
        } catch (error: HttpException) {
            if (isRetryableHttpStatus(error.code())) {
                // A temporary server-side failure is queued like a connectivity loss, as creates
                // are; the sync pass re-checks whether the PATCH landed before retrying it.
                queueEdit(edit, localEntity, pending)
            } else {
                Result.failure(error)
            }
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /** Queues [edit] in [pending], the outbox of the server the edit was submitted for. */
    private suspend fun queueEdit(
        edit: PendingEditEntity,
        localEntity: NetBoxObjectEntity,
        pending: PendingEditDao,
    ): Result<EditSubmission> {
        dropIfClosed("queued edit of ${edit.endpointPath}${edit.id}") {
            pending.putPendingAndCache(edit, localEntity)
        } ?: return Result.failure(ActiveServerChangedException("queued edit"))
        return Result.success(EditSubmission.Queued)
    }

    /** The server's current copy when it already contains [patch]; null if not or unreachable. */
    private suspend fun fetchIfPatchApplied(
        endpointPath: String,
        id: Int,
        patch: JsonObject,
        pin: ServerPin? = null,
    ): JsonObject? =
        try {
            api.getObject("$endpointPath$id/", pin).takeIf { patchApplied(patch, it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    /** Deletes an object immediately when possible, or hides it and queues the DELETE offline. */
    suspend fun deleteObject(
        endpointPath: String,
        id: Int,
        offline: Boolean,
    ): Result<DeleteSubmission> {
        val server = serverGuard.capture()
        return outboxMutex.withLock { deleteObjectLocked(endpointPath, id, offline, server) }
    }

    private suspend fun deleteObjectLocked(
        endpointPath: String,
        id: Int,
        offline: Boolean,
        server: ActiveServerToken,
    ): Result<DeleteSubmission> {
        // See submitEditLocked: never send this server's delete to the other server.
        serverGuard.staleOrNull(server.epoch, "delete of $endpointPath$id")?.let {
            return Result.failure(it)
        }
        val pending = server.dao(CacheDaos::pendingEditDao, pendingEditDao)
        val existing = pending.get(endpointPath, id)
        if (existing?.originalKind == PendingEditEntity.CREATE_QUEUED) {
            dropIfClosed("delete of queued create $endpointPath$id") {
                pending.dropPendingRemoveCache(endpointPath, id)
            } ?: return Result.failure(ActiveServerChangedException("delete of $endpointPath$id"))
            return Result.success(DeleteSubmission.Deleted)
        }

        val cached = genericObjectRepository.cachedObjects(endpointPath).firstOrNull { it.id == id }
        val baseJson = existing?.baseJson ?: cached?.json ?: "{}"
        if (offline) {
            dropIfClosed("queued delete of $endpointPath$id") {
                queueDelete(endpointPath, id, baseJson, existing, pending)
            } ?: return Result.failure(ActiveServerChangedException("delete of $endpointPath$id"))
            return Result.success(DeleteSubmission.Queued)
        }

        return try {
            api.deleteObject("$endpointPath$id/", server.server)
            dropIfClosed("cache of deleted $endpointPath$id") {
                pending.dropPendingRemoveCache(endpointPath, id)
            }
            Result.success(DeleteSubmission.Deleted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ServerChangedIOException) {
            Result.failure(ActiveServerChangedException("delete of $endpointPath$id"))
        } catch (_: IOException) {
            dropIfClosed("queued delete of $endpointPath$id") {
                queueDelete(endpointPath, id, baseJson, existing, pending)
            } ?: return Result.failure(ActiveServerChangedException("delete of $endpointPath$id"))
            Result.success(DeleteSubmission.Queued)
        } catch (error: HttpException) {
            if (error.code() == 404) {
                dropIfClosed("cache of deleted $endpointPath$id") {
                    pending.dropPendingRemoveCache(endpointPath, id)
                }
                Result.success(DeleteSubmission.Deleted)
            } else {
                Result.failure(error)
            }
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /**
     * Retries queued creates, deletes and edits before the normal cache sync can overwrite local
     * views. A transient failure (offline, 5xx, 408, 429) stops the run and is returned as
     * [PendingSyncResult.retryableFailure]; a permanent 4xx marks just that row
     * [PendingEditEntity.REJECTED] with the server's message and moves on (NBC-459).
     */
    suspend fun syncPending(pass: ActiveServerToken = serverGuard.capture()): PendingSyncResult {
        // NBC-497: one capture per pass (a sync pass hands in its own). Every request below is
        // pinned to this server and every
        // outbox/cache write goes through its database, so the rows of this server's outbox are
        // only ever uploaded to this server. A switch mid-pass ends the pass at the next step
        // boundary (the next pass, on whichever server is active then, starts normally).
        val pending = pass.dao(CacheDaos::pendingEditDao, pendingEditDao)
        val created = mutableListOf<ReconciledItem>()
        val deleted = mutableListOf<ReconciledItem>()
        val edited = mutableListOf<ReconciledItem>()
        fun result(failure: Throwable? = null) =
            PendingSyncResult(
                reconciliation =
                    ReconciliationSummary(
                        created = created.toList(),
                        edited = edited.toList(),
                        deleted = deleted.toList(),
                    ),
                retryableFailure = failure,
            )

        fun switched(): ActiveServerChangedException? =
            serverGuard.staleOrNull(pass.epoch, "queued mutation upload")

        switched()?.let {
            return result(it)
        }
        for (snapshot in pending.getQueuedCreates()) {
            switched()?.let {
                return result(it)
            }
            val failure = outboxMutex.withLock {
                uploadCreate(pass, snapshot.endpointPath, snapshot.id)?.let { (item, error) ->
                    item?.let(created::add)
                    error
                }
            }
            if (failure != null) return result(failure)
        }

        for (snapshot in pending.getQueuedDeletes()) {
            switched()?.let {
                return result(it)
            }
            val failure = outboxMutex.withLock {
                uploadDelete(pass, snapshot.endpointPath, snapshot.id)?.let { (item, error) ->
                    item?.let(deleted::add)
                    error
                }
            }
            if (failure != null) return result(failure)
        }

        for (snapshot in pending.getQueuedEdits()) {
            switched()?.let {
                return result(it)
            }
            val failure = outboxMutex.withLock {
                uploadEdit(pass, snapshot.endpointPath, snapshot.id)?.let { (item, error) ->
                    item?.let(edited::add)
                    error
                }
            }
            if (failure != null) return result(failure)
        }
        return result()
    }

    /**
     * One upload step's outcome: null when the row is no longer queued (nothing happened), else the
     * reconciled item (if it completed) and/or the retryable failure that must stop the run.
     */
    private data class Step(val item: ReconciledItem?, val failure: Throwable?)

    private fun done(item: ReconciledItem?) = Step(item, null)

    private fun stop(failure: Throwable) = Step(null, failure)

    private suspend fun uploadCreate(
        pass: ActiveServerToken,
        endpointPath: String,
        id: Int,
    ): Step? {
        val pending = pass.dao(CacheDaos::pendingEditDao, pendingEditDao)
        // Re-read under the lock: it may have been edited, reverted or already completed.
        val edit =
            pending.get(endpointPath, id)?.takeIf {
                it.state == PendingEditEntity.CREATE_QUEUED
            } ?: return null
        val body = decode(edit.patchJson)

        // A body that points at another queued create's negative local id can only be sent once
        // that create has its real id (completeCreate rewrites the reference then). Creates run in
        // creation order, so the parent normally went first; if it is still queued, wait for the
        // next pass; if the server rejected it, this one can never succeed.
        for (reference in localIdReferences(body)) {
            val owners = pending.getAllWithId(reference)
            if (owners.any { it.state == PendingEditEntity.CREATE_QUEUED }) return null
            if (owners.any { it.state == PendingEditEntity.REJECTED }) {
                reject(
                    pending,
                    edit,
                    text.string(R.string.pending_depends_on_rejected_create, reference),
                )
                return null
            }
        }

        return try {
            if (edit.inFlightAt != null) {
                // A previous attempt may have reached the server before the connection dropped:
                // look for the object before POSTing a duplicate.
                findExistingCreate(endpointPath, body, pass.server)?.let { existing ->
                    return done(completeCreate(pending, edit, existing))
                }
            }
            // Persist the marker before the request: if the process dies or the response is lost,
            // the next attempt knows to reconcile first.
            val marked = edit.copy(inFlightAt = System.currentTimeMillis())
            pending.upsert(marked)
            done(completeCreate(pending, marked, api.createObject(endpointPath, body, pass.server)))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ServerChangedIOException) {
            stop(ActiveServerChangedException("create upload of $endpointPath"))
        } catch (_: IOException) {
            stop(IOException(text.string(R.string.pending_offline_create_upload_failed)))
        } catch (error: HttpException) {
            if (isRetryableHttpStatus(error.code())) {
                stop(error)
            } else {
                reject(pending, edit, error.describe())
                null
            }
        } catch (error: Exception) {
            Timber.w(error, "Offline create sync failed for %s/%d", endpointPath, id)
            syncIssueReporter.report(
                text.string(
                    R.string.pending_report_create_failed,
                    endpointPath,
                    error.displayMessage(text).toString(),
                )
            )
            null
        }
    }

    /** Looks the create's object up on the server by its identifying fields (NBC-460). */
    private suspend fun findExistingCreate(
        endpointPath: String,
        body: JsonObject,
        pin: ServerPin?,
    ): JsonObject? {
        val identity = createIdentity(body) ?: return null
        val page = api.listObjects(endpointPath, identity.queryParams(), pin)
        return findCreateMatch(identity, page.results)
    }

    /** Atomically swaps the local placeholder for the server object and remaps references. */
    private suspend fun completeCreate(
        pending: PendingEditDao,
        edit: PendingEditEntity,
        server: JsonObject,
    ): ReconciledItem {
        val serverId =
            (server["id"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                ?: error(text.string(R.string.pending_netbox_returned_no_id, edit.endpointPath))
        val rewrittenRows = mutableListOf<PendingEditEntity>()
        val rewrittenCache = mutableListOf<NetBoxObjectEntity>()
        for (row in pending.getQueuedAndRejected()) {
            if (row.endpointPath == edit.endpointPath && row.id == edit.id) continue
            val patch = remapLocalId(decode(row.patchJson), edit.id, serverId)
            val local = remapLocalId(decode(row.localJson), edit.id, serverId)
            if (encode(patch) == row.patchJson && encode(local) == row.localJson) continue
            rewrittenRows += row.copy(patchJson = encode(patch), localJson = encode(local))
            if (row.state != PendingEditEntity.DELETE_QUEUED) {
                runCatching { genericObjectRepository.localEntity(row.endpointPath, local) }
                    .getOrNull()
                    ?.let(rewrittenCache::add)
            }
        }
        pending.completeCreate(
            edit.endpointPath,
            edit.id,
            genericObjectRepository.localEntity(edit.endpointPath, server),
            rewrittenRows,
            rewrittenCache,
        )
        return reconciledItem(edit.endpointPath, server, edit.localJson)
    }

    private suspend fun uploadDelete(
        pass: ActiveServerToken,
        endpointPath: String,
        id: Int,
    ): Step? {
        val pending = pass.dao(CacheDaos::pendingEditDao, pendingEditDao)
        val edit =
            pending.get(endpointPath, id)?.takeIf {
                it.state == PendingEditEntity.DELETE_QUEUED
            } ?: return null
        val item =
            reconciledItem(
                endpointPath,
                JsonObject(mapOf("id" to JsonPrimitive(id))),
                edit.localJson,
            )
        return try {
            api.deleteObject("$endpointPath$id/", pass.server)
            pending.dropPendingRemoveCache(endpointPath, id)
            done(item)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ServerChangedIOException) {
            stop(ActiveServerChangedException("delete upload of $endpointPath$id"))
        } catch (_: IOException) {
            stop(IOException(text.string(R.string.pending_queued_delete_upload_failed)))
        } catch (error: HttpException) {
            when {
                error.code() == 404 -> {
                    pending.dropPendingRemoveCache(endpointPath, id)
                    done(item)
                }
                isRetryableHttpStatus(error.code()) -> stop(error)
                else -> {
                    // Typically 409: still referenced elsewhere. Bring the object back into the
                    // cache so it is not left invisible while the user reads the error.
                    reject(pending, edit, error.describe(), restoreBase = true)
                    null
                }
            }
        } catch (error: Exception) {
            Timber.w(error, "Pending delete sync failed for %s/%d", endpointPath, id)
            syncIssueReporter.report(
                text.string(
                    R.string.pending_report_delete_failed,
                    "$endpointPath$id",
                    error.displayMessage(text).toString(),
                )
            )
            null
        }
    }

    private suspend fun uploadEdit(pass: ActiveServerToken, endpointPath: String, id: Int): Step? {
        val pending = pass.dao(CacheDaos::pendingEditDao, pendingEditDao)
        val edit =
            pending.get(endpointPath, id)?.takeIf { it.state == PendingEditEntity.QUEUED }
                ?: return null
        return try {
            val patch = decode(edit.patchJson)
            val server = api.getObject("$endpointPath$id/", pass.server)
            if (patchApplied(patch, server)) {
                // Already on the server (a PATCH whose response was lost) - not a conflict.
                pending.dropPendingAndCache(
                    endpointPath,
                    id,
                    genericObjectRepository.localEntity(endpointPath, server),
                )
                return done(reconciledItem(endpointPath, server, edit.localJson))
            }
            if (hasChanged(decode(edit.baseJson), server)) {
                pending.upsert(
                    edit.copy(state = PendingEditEntity.CONFLICT, serverJson = encode(server))
                )
                return null
            }
            val updated = api.patchObject("$endpointPath$id/", patch, pass.server)
            pending.dropPendingAndCache(
                endpointPath,
                id,
                genericObjectRepository.localEntity(endpointPath, updated),
            )
            done(reconciledItem(endpointPath, updated, edit.localJson))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ServerChangedIOException) {
            stop(ActiveServerChangedException("edit upload of $endpointPath$id"))
        } catch (_: IOException) {
            // Leave the edit queued for the next scheduled/manual sync.
            stop(IOException(text.string(R.string.pending_queued_edit_upload_failed)))
        } catch (error: HttpException) {
            if (isRetryableHttpStatus(error.code())) {
                stop(error)
            } else {
                reject(pending, edit, error.describe())
                null
            }
        } catch (error: Exception) {
            Timber.w(error, "Pending edit sync failed for %s/%d", endpointPath, id)
            syncIssueReporter.report(
                text.string(
                    R.string.pending_report_edit_failed,
                    "$endpointPath$id",
                    error.displayMessage(text).toString(),
                )
            )
            null
        }
    }

    /**
     * Parks a mutation the server permanently refused: it is kept with its error, never retried,
     * excluded from [hasQueuedMutations], reported as a sync issue and shown by the pending-changes
     * screen, where the user reverts (discards) it (NBC-459).
     */
    private suspend fun reject(
        pending: PendingEditDao,
        edit: PendingEditEntity,
        message: String,
        restoreBase: Boolean = false,
    ) {
        val rejected =
            edit.copy(
                state = PendingEditEntity.REJECTED,
                errorMessage = message,
                inFlightAt = null,
            )
        val base =
            if (restoreBase) {
                runCatching {
                        genericObjectRepository.localEntity(
                            edit.endpointPath,
                            decode(edit.baseJson),
                        )
                    }
                    .getOrNull()
            } else null
        if (base != null) pending.putPendingAndCache(rejected, base) else pending.upsert(rejected)
        Timber.w(
            "Queued %s for %s/%d rejected: %s",
            edit.originalKind,
            edit.endpointPath,
            edit.id,
            message,
        )
        syncIssueReporter.report(
            text.string(
                R.string.pending_report_change_rejected,
                listOfNotNull(edit.objectType(), edit.objectName(json)).joinToString(" "),
                message,
            )
        )
    }

    private suspend fun queueDelete(
        endpointPath: String,
        id: Int,
        baseJson: String,
        existing: PendingEditEntity?,
        pending: PendingEditDao = pendingEditDao,
    ) {
        pending.putPendingRemoveCache(
            PendingEditEntity(
                endpointPath = endpointPath,
                id = id,
                baseJson = baseJson,
                localJson = baseJson,
                patchJson = "{}",
                state = PendingEditEntity.DELETE_QUEUED,
                serverJson = null,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
        )
    }

    /**
     * Applies the selected local fields, after confirming the conflict's server snapshot is
     * current.
     */
    suspend fun resolveConflict(edit: PendingEditEntity, keepLocalKeys: Set<String>): Result<Unit> =
        outboxMutex.withLock {
            // NBC-497: pinned to the server captured here, written to its database.
            val pass = serverGuard.capture()
            val pending = pass.dao(CacheDaos::pendingEditDao, pendingEditDao)
            val savedServer =
                edit.serverJson
                    ?: return@withLock Result.failure(
                        IllegalStateException(
                            text.string(R.string.pending_conflict_has_no_server_snapshot)
                        )
                    )
            try {
                val currentServer = api.getObject("${edit.endpointPath}${edit.id}/", pass.server)
                if (hasChanged(decode(savedServer), currentServer)) {
                    pending.upsert(edit.copy(serverJson = encode(currentServer)))
                    return@withLock Result.failure(
                        StaleConflictException(text.string(R.string.pending_server_changed_again))
                    )
                }
                val local = decode(edit.localJson)
                val patch =
                    JsonObject(
                        keepLocalKeys.mapNotNull { key -> local[key]?.let { key to it } }.toMap()
                    )
                val result =
                    if (patch.isNotEmpty()) {
                        api.patchObject("${edit.endpointPath}${edit.id}/", patch, pass.server)
                    } else currentServer
                pending.dropPendingAndCache(
                    edit.endpointPath,
                    edit.id,
                    genericObjectRepository.localEntity(edit.endpointPath, result),
                )
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ServerChangedIOException) {
                Result.failure(
                    ActiveServerChangedException("resolution of ${edit.endpointPath}${edit.id}")
                )
            } catch (error: Exception) {
                Result.failure(error)
            }
        }

    private fun decode(raw: String): JsonObject =
        json.decodeFromString(JsonObject.serializer(), raw)

    private fun encode(value: JsonObject): String =
        json.encodeToString(JsonObject.serializer(), value)

    private fun merge(base: JsonObject, patch: JsonObject): JsonObject =
        JsonObject(
            buildMap {
                putAll(base)
                putAll(patch)
            }
        )

    private fun hasChanged(base: JsonObject, server: JsonObject): Boolean {
        val baseVersion = version(base)
        val serverVersion = version(server)
        return if (baseVersion != null && serverVersion != null) {
            baseVersion != serverVersion
        } else {
            base != server
        }
    }

    private fun version(value: JsonObject): String? =
        (value["last_updated"] as? JsonPrimitive)?.contentOrNull

    private suspend fun queueCreate(
        endpointPath: String,
        body: JsonObject,
        maybeReachedServer: Boolean = false,
        pending: PendingEditDao = pendingEditDao,
    ): CreateSubmission.Queued {
        var localId = nextLocalId()
        while (pending.get(endpointPath, localId) != null) localId = nextLocalId()
        val local =
            JsonObject(
                buildMap {
                    putAll(body)
                    put("id", JsonPrimitive(localId))
                    put("display", JsonPrimitive(displayFor(body)))
                }
            )
        pending.putPendingAndCache(
            PendingEditEntity(
                endpointPath = endpointPath,
                id = localId,
                baseJson = "{}",
                localJson = encode(local),
                patchJson = encode(body),
                state = PendingEditEntity.CREATE_QUEUED,
                serverJson = null,
                createdAt = System.currentTimeMillis(),
                inFlightAt = if (maybeReachedServer) System.currentTimeMillis() else null,
            ),
            genericObjectRepository.localEntity(endpointPath, local),
        )
        return CreateSubmission.Queued(local)
    }

    private fun nextLocalId(): Int {
        val positive = (System.nanoTime() and 0x7fffffffL).toInt().coerceAtLeast(1)
        return -positive
    }

    private fun withDisplay(value: JsonObject): JsonObject =
        JsonObject(
            buildMap {
                putAll(value)
                put("display", JsonPrimitive(displayFor(value)))
            }
        )

    private fun displayOrNull(value: JsonObject): String? = value.objectName()

    private fun displayFor(value: JsonObject): String =
        displayOrNull(value) ?: text.string(R.string.pending_item_fallback)

    private fun reconciledItem(
        endpointPath: String,
        server: JsonObject,
        fallbackLocalJson: String,
    ): ReconciledItem {
        val fallback =
            runCatching {
                    decode(fallbackLocalJson)
                }
                .getOrDefault(JsonObject(emptyMap()))
        return ReconciledItem(
            endpointPath = endpointPath,
            id = (server["id"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0,
            display = displayOrNull(server) ?: displayFor(fallback),
        )
    }
}
