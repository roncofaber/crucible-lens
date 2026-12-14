@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
@file:Suppress("CAST_NEVER_SUCCEEDS")

package crucible.lens.data.cache

import crucible.lens.data.model.Project
import crucible.lens.platform.PlatformContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.*

private val json = Json { ignoreUnknownKeys = true }
private const val LEGACY_CACHE_FILE = "projects_cache.json"
private const val LEGACY_CONTENT_CACHE_FILE = "project_contents_cache.json"
private const val CACHE_FILE_PREFIX = "projects_cache_"
private const val CONTENT_CACHE_FILE_PREFIX = "project_contents_cache_"
private const val CACHE_DIRECTORY = "project_cache"
private val storageMutex = Mutex()

private fun libraryDirectory(): String {
    val paths = NSSearchPathForDirectoriesInDomains(NSLibraryDirectory, NSUserDomainMask, true)
    return paths.firstOrNull() as? String ?: ""
}

private fun legacyCachesDirectory(): String {
    val paths = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
    return paths.firstOrNull() as? String ?: ""
}

private fun storageDirectory(): String {
    val dir = "${libraryDirectory()}/$CACHE_DIRECTORY"
    NSFileManager.defaultManager.createDirectoryAtPath(
        dir,
        withIntermediateDirectories = true,
        attributes = null,
        error = null
    )
    return dir
}

private fun legacyCacheFile(): String = "${libraryDirectory()}/$LEGACY_CACHE_FILE"

private fun legacyContentCacheFile(): String = "${libraryDirectory()}/$LEGACY_CONTENT_CACHE_FILE"

private fun legacyCachesFile(owner: ProjectCacheOwner): String =
    "${legacyCachesDirectory()}/$CACHE_FILE_PREFIX${owner.storageKey()}.json"

private fun legacyCachesContentFile(owner: ProjectCacheOwner): String =
    "${legacyCachesDirectory()}/$CONTENT_CACHE_FILE_PREFIX${owner.storageKey()}.json"

private fun cacheFile(owner: ProjectCacheOwner): String =
    "${storageDirectory()}/$CACHE_FILE_PREFIX${owner.storageKey()}.json"

private fun contentCacheFile(owner: ProjectCacheOwner): String =
    "${storageDirectory()}/$CONTENT_CACHE_FILE_PREFIX${owner.storageKey()}.json"

private fun readContents(path: String): CachedProjectContents? = runCatching {
    val text = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
        ?: return null
    decodeProjectContents(text)
}.getOrNull()

private fun writeContents(path: String, contents: CachedProjectContents) {
    val encoded = encodeProjectContents(contents)
    check((encoded as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null))
}

actual object PersistentProjectCache {

    actual suspend fun save(context: PlatformContext, owner: ProjectCacheOwner, projects: List<Project>): Unit = withContext(Dispatchers.Default) {
        try {
            storageMutex.withLock {
                val data = CachedProjects(owner.accountId, owner.serverUrl, projects, (NSDate().timeIntervalSince1970 * 1000.0).toLong())
                val encoded = json.encodeToString(data)
                check((encoded as NSString).writeToFile(cacheFile(owner), atomically = true, encoding = NSUTF8StringEncoding, error = null))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {}
    }

    actual suspend fun load(context: PlatformContext, owner: ProjectCacheOwner): List<Project>? = withContext(Dispatchers.Default) {
        try {
            storageMutex.withLock {
                val manager = NSFileManager.defaultManager
                val path = cacheFile(owner)
                val cachesPath = legacyCachesFile(owner)
                val legacyPath = legacyCacheFile()
                val source = when {
                    manager.fileExistsAtPath(path) -> path
                    manager.fileExistsAtPath(cachesPath) -> cachesPath
                    else -> legacyPath
                }
                val text = NSString.stringWithContentsOfFile(source, encoding = NSUTF8StringEncoding, error = null)
                    ?: return@withLock null
                val data = json.decodeFromString<CachedProjects>(text).migrate(owner)
                if (data == null) {
                    manager.removeItemAtPath(source, error = null)
                    return@withLock null
                }
                if (source != path) {
                    check((json.encodeToString(data) as NSString).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null))
                    manager.removeItemAtPath(source, error = null)
                }
                data.projects
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
    }

    actual suspend fun saveContent(context: PlatformContext, owner: ProjectCacheOwner, content: CachedProjectContent): Unit = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val manager = NSFileManager.defaultManager
            val path = contentCacheFile(owner)
            val cachesPath = legacyCachesContentFile(owner)
            val legacyPath = legacyContentCacheFile()
            val source = when {
                manager.fileExistsAtPath(path) -> path
                manager.fileExistsAtPath(cachesPath) -> cachesPath
                else -> legacyPath
            }
            val current = readContents(source)?.migrate(owner)
                ?: CachedProjectContents(accountId = owner.accountId, serverUrl = owner.serverUrl)
            writeContents(path, current.copy(projects = current.projects + (content.projectMfid to content)))
            if (source != path) manager.removeItemAtPath(source, error = null)
        }
    }

    actual suspend fun loadContent(context: PlatformContext, owner: ProjectCacheOwner, projectMfid: String): CachedProjectContent? = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val manager = NSFileManager.defaultManager
            val path = contentCacheFile(owner)
            val cachesPath = legacyCachesContentFile(owner)
            val legacyPath = legacyContentCacheFile()
            val source = when {
                manager.fileExistsAtPath(path) -> path
                manager.fileExistsAtPath(cachesPath) -> cachesPath
                else -> legacyPath
            }
            val contents = readContents(source)
            val migrated = contents?.migrate(owner)
            if (contents != null && migrated == null) {
                manager.removeItemAtPath(source, error = null)
            } else if (migrated != null && source != path) {
                writeContents(path, migrated)
                manager.removeItemAtPath(source, error = null)
            }
            migrated?.contentFor(owner, projectMfid)
        }
    }

    actual suspend fun loadContents(context: PlatformContext, owner: ProjectCacheOwner, projectMfids: Set<String>): List<CachedProjectContent> = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val manager = NSFileManager.defaultManager
            val path = contentCacheFile(owner)
            val cachesPath = legacyCachesContentFile(owner)
            val legacyPath = legacyContentCacheFile()
            val source = when {
                manager.fileExistsAtPath(path) -> path
                manager.fileExistsAtPath(cachesPath) -> cachesPath
                else -> legacyPath
            }
            val contents = readContents(source)
            val migrated = contents?.migrate(owner)
            if (contents != null && migrated == null) {
                manager.removeItemAtPath(source, error = null)
            } else if (migrated != null && source != path) {
                writeContents(path, migrated)
                manager.removeItemAtPath(source, error = null)
            }
            migrated
                ?.projects
                ?.filterKeys { it in projectMfids }
                ?.values
                ?.toList()
                ?: emptyList()
        }
    }

    actual suspend fun removeContent(context: PlatformContext, owner: ProjectCacheOwner, projectMfid: String): Unit = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val path = contentCacheFile(owner)
            val current = readContents(path)?.migrate(owner) ?: return@withLock
            writeContents(path, current.copy(projects = current.projects - projectMfid))
        }
    }

    actual suspend fun retainContents(context: PlatformContext, owner: ProjectCacheOwner, projectMfids: Set<String>): Unit = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val path = contentCacheFile(owner)
            val current = readContents(path)?.migrate(owner) ?: return@withLock
            writeContents(path, current.retaining(projectMfids))
        }
    }

    actual suspend fun clear(context: PlatformContext): Unit = withContext(Dispatchers.Default) {
        try {
            storageMutex.withLock {
                val manager = NSFileManager.defaultManager
                manager.removeItemAtPath(legacyCacheFile(), error = null)
                manager.removeItemAtPath(legacyContentCacheFile(), error = null)
                manager.removeItemAtPath("${libraryDirectory()}/$CACHE_DIRECTORY", error = null)
                val caches = legacyCachesDirectory()
                val files = manager.contentsOfDirectoryAtPath(caches, error = null)?.filterIsInstance<String>().orEmpty()
                files.filter {
                    it.startsWith(CACHE_FILE_PREFIX) || it.startsWith(CONTENT_CACHE_FILE_PREFIX)
                }.forEach { manager.removeItemAtPath("$caches/$it", error = null) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {}
    }

    actual suspend fun getCacheAgeHours(context: PlatformContext, owner: ProjectCacheOwner): Long? = withContext(Dispatchers.Default) {
        try {
            storageMutex.withLock {
                val text = NSString.stringWithContentsOfFile(cacheFile(owner), encoding = NSUTF8StringEncoding, error = null)
                    ?: return@withLock null
                val data = json.decodeFromString<CachedProjects>(text)
                if (!data.belongsTo(owner)) return@withLock null
                val now = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
                (now - data.cachedAt) / 3_600_000L
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
    }
}
