package chromahub.rhythm.app.infrastructure.audio.cue

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import chromahub.rhythm.app.features.local.data.database.entity.SongEntity
import chromahub.rhythm.app.infrastructure.provider.RhythmAlbumArtProvider
import chromahub.rhythm.app.util.StoragePathUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.text.Normalizer
import java.util.Locale

/**
 * Discovers CUE/CD images and turns them into virtual [SongEntity] rows.
 *
 * Two sources are supported:
 *  1. SAF tree URIs stored in [CueLibraryRegistry] (the only way to read `.cue`/`.bin`
 *     under `/sdcard` on Android 11+ without broad storage permissions). Trees are
 *     enumerated recursively with DocumentsContract; `.cue` documents are parsed and
 *     their FILE targets looked up by display name next to the sheet.
 *  2. `whitelistedFolders` paths that are directly readable as [File] (legacy / sideloaded
 *     storage), scanned best-effort and silently skipped on SecurityException.
 *
 * Recognised backing images:
 *  - raw CDDA: FILE type BINARY (or MOTOROLA/INTEL) whose size is a positive
 *    multiple of 2352 bytes;
 *  - PCM WAVE: FILE type WAVE/WAV in 16-bit stereo 44.1 kHz RIFF/WAVE form.
 * Other FILE targets are left to the normal MediaStore pipeline.
 */
object CueImageScanner {
    private const val TAG = "CueImageScanner"
    private const val MAX_CUE_BYTES = 2 * 1024 * 1024
    private const val BYTES_PER_FRAME = CueFrames.BYTES_PER_FRAME
    private val yearRegex = Regex("\\d{4}")

    /**
     * Scans all registered SAF trees plus the given whitelisted folders, replaces the
     * persisted virtual-track registry and returns the virtual songs for this pass.
     * Any per-sheet or per-tree failure is logged and skipped; this never throws for
     * unreadable media.
     */
    fun scan(context: Context, whitelistedFolders: List<String> = emptyList()): List<SongEntity> {
        val appContext = context.applicationContext
        val previous = CueLibraryRegistry.getAllTracks(appContext)
        val usedSongIds = HashSet<String>()
        val records = ArrayList<CueTrackRecord>()
        val safCoverByCueUri = HashMap<String, String>()

        val treeUris = CueLibraryRegistry.getTreeUris(appContext)
        if (treeUris.isNotEmpty()) {
            scanSafTrees(appContext, treeUris, previous, usedSongIds, records, safCoverByCueUri)
        }
        for (folderPath in whitelistedFolders.distinct()) {
            scanFileFolder(appContext, folderPath, previous, usedSongIds, records)
        }

        CueLibraryRegistry.replaceAllTracks(appContext, records)
        return records.mapNotNull { record ->
            try {
                val song = record.toSongEntity()
                val artworkUri = safCoverByCueUri[record.cueUri]
                    ?: RhythmAlbumArtProvider.buildSongUri(
                        song.id,
                        song.path,
                        song.albumId
                    ).toString()
                song.copy(
                    artworkUri = artworkUri
                )
            } catch (e: Exception) {
                Log.w(TAG, "Invalid CUE record ${record.songId}", e)
                null
            }
        }
    }

    // ---- SAF trees -----------------------------------------------------------

    private fun scanSafTrees(
        context: Context,
        treeUris: List<String>,
        previous: Map<String, CueTrackRecord>,
        usedSongIds: MutableSet<String>,
        records: MutableList<CueTrackRecord>,
        safCoverByCueUri: MutableMap<String, String>
    ) {
        val resolver = context.contentResolver
        val folderCoverCache = HashMap<String, String?>()
        for (treeUriString in treeUris) {
            val treeUri = try {
                Uri.parse(treeUriString)
            } catch (_: Exception) {
                continue
            }
            if (!"content".equals(treeUri.scheme, ignoreCase = true)) continue
            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
                val treePath = StoragePathUtils.getPathFromTreeUri(context, treeUri)
                val nodes = ArrayList<DocNode>()
                val childrenByParent = HashMap<String, MutableList<DocNode>>()
                val nodesByName = HashMap<String, MutableList<DocNode>>()
                val visited = HashSet<String>()
                visited.add(rootDocId)
                collectDocumentNodes(resolver, treeUri, rootDocId, nodes, childrenByParent, nodesByName, visited)
                if (nodes.isEmpty()) continue

                for (node in nodes) {
                    if (!node.displayName.lowercase(Locale.ROOT).endsWith(".cue")) continue
                    val bytes = readDocumentBytes(context, node.documentUri) ?: continue
                    val sheet = try {
                        CueParser.parse(bytes)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to parse CUE ${node.displayName}", e)
                        null
                    } ?: continue
                    val folderKey = "$treeUriString|${node.parentDocId}"
                    val cachedCoverUri = if (folderCoverCache.containsKey(folderKey)) {
                        folderCoverCache[folderKey]
                    } else {
                        val coverNode = findBestSafCover(childrenByParent[node.parentDocId].orEmpty())
                        val cached = coverNode?.let { cacheSafCover(context, it) }
                        folderCoverCache[folderKey] = cached
                        cached
                    }
                    if (cachedCoverUri != null) {
                        safCoverByCueUri[node.documentUri.toString()] = cachedCoverUri
                    }
                    val imageCache = HashMap<String, ResolvedImage?>()
                    addSheetRecords(
                        context = context,
                        cueUri = node.documentUri.toString(),
                        cueDisplayName = node.displayName,
                        cueLastModified = node.lastModified,
                        sourceKind = "saf",
                        // Keep a real display path so the library's whitelist/blacklist
                        // folder filter can place virtual CUE tracks in their folder.
                        path = treePath?.takeIf { it.isNotBlank() }
                            ?.let { File(it, node.relativePath).absolutePath },
                        sheet = sheet,
                        resolveImage = { track ->
                            val fileKey = normalizeFileKey(track.filePath)
                            if (imageCache.containsKey(fileKey)) {
                                imageCache[fileKey]
                            } else {
                                val resolved = resolveSafImage(
                                    context,
                                    node,
                                    track,
                                    childrenByParent,
                                    nodesByName,
                                    treePath,
                                    rootDocId
                                )
                                imageCache[fileKey] = resolved
                                resolved
                            }
                        },
                        previous = previous,
                        usedSongIds = usedSongIds,
                        records = records
                    )
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "No persisted access to CUE tree $treeUriString", e)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to scan CUE tree $treeUriString", e)
            }
        }
    }

    private fun findBestSafCover(children: List<DocNode>): DocNode? {
        val allowedExt = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
        var bestScore = 0
        var bestNode: DocNode? = null
        for (node in children) {
            val ext = node.displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in allowedExt) continue
            var score = 1 + when (ext) {
                "jpg" -> 3
                "png" -> 2
                "jpeg" -> 1
                else -> 0
            }
            val nameLower = node.displayName.substringBeforeLast('.').lowercase(Locale.ROOT)
            when {
                nameLower == "albumart" -> score += 24
                nameLower in setOf("cover", "front", "封面") -> score += 20
                nameLower.startsWith("albumart") -> score += 16
                nameLower.startsWith("cover") || nameLower.startsWith("front") ||
                    nameLower.startsWith("封面") -> score += 12
                nameLower.contains("albumart") -> score += 8
                nameLower.contains("cover") || nameLower.contains("front") -> score += 4
            }
            if (score > bestScore) {
                bestScore = score
                bestNode = node
            }
        }
        return bestNode
    }

    private fun cacheSafCover(context: Context, coverNode: DocNode): String? {
        return try {
            val dir = File(context.filesDir, "cue_artwork").apply { mkdirs() }
            val ext = coverNode.displayName.substringAfterLast('.', "jpg")
                .lowercase(Locale.ROOT)
                .takeIf { it in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif") } ?: "jpg"
            val key = "%08x".format(coverNode.documentId.hashCode())
            val out = File(dir, "${key}_${coverNode.lastModified}_${coverNode.size}.$ext")
            if (!out.exists() || out.length() == 0L) {
                context.contentResolver.openInputStream(coverNode.documentUri)?.use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                } ?: return null
            }
            Uri.fromFile(out).toString()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cache SAF folder cover ${coverNode.displayName}", e)
            null
        }
    }

    private fun collectDocumentNodes(
        resolver: ContentResolver,
        treeUri: Uri,
        directoryDocId: String,
        out: MutableList<DocNode>,
        childrenByParent: MutableMap<String, MutableList<DocNode>>,
        byName: MutableMap<String, MutableList<DocNode>>,
        visited: MutableSet<String>,
        relativePathPrefix: String = ""
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, directoryDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val subDirectories = ArrayList<Pair<String, String>>()
        var cursor: android.database.Cursor? = null
        try {
            cursor = resolver.query(childrenUri, projection, null, null, null) ?: return
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIndex) ?: continue
                val name = cursor.getString(nameIndex) ?: continue
                val mimeType = cursor.getString(mimeIndex) ?: ""
                val relativePath = if (relativePathPrefix.isEmpty()) {
                    name
                } else {
                    "$relativePathPrefix/$name"
                }
                if (DocumentsContract.Document.MIME_TYPE_DIR == mimeType) {
                    subDirectories.add(docId to relativePath)
                    continue
                }
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L
                val modified = if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) cursor.getLong(modifiedIndex) else 0L
                val node = DocNode(
                    documentId = docId,
                    displayName = name,
                    mimeType = mimeType,
                    size = size,
                    lastModified = modified,
                    parentDocId = directoryDocId,
                    documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                    relativePath = relativePath
                )
                out.add(node)
                childrenByParent.getOrPut(directoryDocId) { ArrayList() }.add(node)
                byName.getOrPut(normalizeName(name)) { ArrayList() }.add(node)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to list SAF directory $directoryDocId", e)
        } finally {
            try {
                cursor?.close()
            } catch (_: Exception) {
            }
        }
        for ((docId, relativePath) in subDirectories) {
            if (!visited.add(docId)) continue
            try {
                collectDocumentNodes(
                    resolver,
                    treeUri,
                    docId,
                    out,
                    childrenByParent,
                    byName,
                    visited,
                    relativePath
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to descend into SAF directory $docId", e)
            }
        }
    }

    private fun resolveSafImage(
        context: Context,
        cueNode: DocNode,
        track: CueTrack,
        childrenByParent: Map<String, List<DocNode>>,
        nodesByName: Map<String, List<DocNode>>,
        treeRootPath: String?,
        rootDocId: String
    ): ResolvedImage? {
        val raw = isRawCddaType(track.fileType)
        val wave = isWaveType(track.fileType)
        if (!raw && !wave) return null
        val fileName = basenameOf(track.filePath)
        if (fileName.isEmpty()) return null
        val normalizedName = normalizeName(fileName)
        val candidates = ArrayList<DocNode>()
        childrenByParent[cueNode.parentDocId].orEmpty().forEach { node ->
            if (normalizeName(node.displayName) == normalizedName) candidates.add(node)
        }
        nodesByName[normalizedName].orEmpty().forEach { node ->
            if (candidates.none { it.documentId == node.documentId }) candidates.add(node)
        }
        if (candidates.isEmpty()) return null
        for (node in candidates) {
            val binSize = resolveDocumentSize(context, node)
            if (binSize <= 0L) continue
            val relativeDocPath = node.documentId
                .takeIf { it.startsWith(rootDocId) }
                ?.removePrefix(rootDocId)
                ?.trimStart('/', '\\')
                ?.takeIf { it.isNotBlank() }
            val imagePath = treeRootPath?.takeIf { it.isNotBlank() }?.let { root ->
                relativeDocPath?.let { rel -> File(root, rel).absolutePath }
            }
            if (raw) {
                if (binSize % BYTES_PER_FRAME != 0L) continue
                return ResolvedImage(
                    binUri = node.documentUri,
                    binSize = binSize,
                    totalFrames = binSize / BYTES_PER_FRAME,
                    lastModified = node.lastModified,
                    pcmDataOffset = 0L,
                    imagePath = imagePath
                )
            }
            val waveInfo = probeWave(context, node.documentUri, binSize) ?: continue
            return ResolvedImage(
                binUri = node.documentUri,
                binSize = binSize,
                totalFrames = waveInfo.totalFrames,
                lastModified = node.lastModified,
                pcmDataOffset = waveInfo.dataOffset,
                imagePath = imagePath
            )
        }
        return null
    }

    private fun probeWave(context: Context, uri: Uri, fileSize: Long): CueWaveInfo? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                CueWaveHeader.probe(input, fileSize)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to probe WAVE header for $uri", e)
            null
        }
    }

    private fun resolveDocumentSize(context: Context, node: DocNode): Long {
        if (node.size > 0L) return node.size
        return try {
            context.contentResolver.openFileDescriptor(node.documentUri, "r")?.use { pfd -> pfd.statSize }
                ?.takeIf { it > 0L } ?: -1L
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query size of ${node.documentUri}", e)
            -1L
        }
    }

    private fun readDocumentBytes(context: Context, uri: Uri): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_CUE_BYTES) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read CUE document $uri", e)
            null
        }
    }

    // ---- Direct File folders -------------------------------------------------

    private fun scanFileFolder(
        context: Context,
        folderPath: String,
        previous: Map<String, CueTrackRecord>,
        usedSongIds: MutableSet<String>,
        records: MutableList<CueTrackRecord>
    ) {
        if (folderPath.isBlank()) return
        val root = File(folderPath)
        val readable = try {
            root.exists() && root.isDirectory && root.canRead()
        } catch (_: SecurityException) {
            false
        }
        if (!readable) {
            // Expected on Android 11+: /sdcard paths are not directly readable; SAF trees cover those.
            Log.d(TAG, "Whitelisted folder not directly readable; skipping CUE discovery: $folderPath")
            return
        }
        val cueFiles = ArrayList<File>()
        try {
            root.walkTopDown()
                .onEnter { dir -> dir == root || !dir.name.startsWith(".") }
                .forEach { file ->
                    if (file.isFile && file.name.lowercase(Locale.ROOT).endsWith(".cue") && file.canRead()) {
                        cueFiles.add(file)
                    }
                }
        } catch (e: SecurityException) {
            Log.d(TAG, "No direct access to whitelisted folder $folderPath")
            return
        } catch (e: Exception) {
            Log.w(TAG, "Failed to walk whitelisted folder $folderPath", e)
            return
        }
        for (cueFile in cueFiles) {
            val sheet = try {
                if (cueFile.length() <= 0L || cueFile.length() > MAX_CUE_BYTES) {
                    null
                } else {
                    val bytes = cueFile.readBytes()
                    if (bytes.size > MAX_CUE_BYTES) null else CueParser.parse(bytes)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to read CUE ${cueFile.absolutePath}", e)
                null
            } ?: continue
            val cueDirectory = cueFile.parentFile
            val imageCache = HashMap<String, ResolvedImage?>()
            addSheetRecords(
                context = context,
                cueUri = Uri.fromFile(cueFile).toString(),
                cueDisplayName = cueFile.name,
                cueLastModified = cueFile.lastModified(),
                sourceKind = "file",
                path = cueFile.absolutePath,
                sheet = sheet,
                resolveImage = { track ->
                    val fileKey = normalizeFileKey(track.filePath)
                    if (imageCache.containsKey(fileKey)) {
                        imageCache[fileKey]
                    } else {
                        val resolved = resolveFileImage(track, cueDirectory)
                        imageCache[fileKey] = resolved
                        resolved
                    }
                },
                previous = previous,
                usedSongIds = usedSongIds,
                records = records
            )
        }
    }

    private fun resolveFileImage(track: CueTrack, cueDirectory: File?): ResolvedImage? {
        val raw = isRawCddaType(track.fileType)
        val wave = isWaveType(track.fileType)
        if (!raw && !wave) return null
        val fileName = basenameOf(track.filePath)
        if (fileName.isEmpty()) return null
        val candidates = ArrayList<File>()
        val relativePath = track.filePath.trim().replace('\\', '/')
        if (relativePath.isNotEmpty() && !relativePath.contains("://") && cueDirectory != null) {
            val direct = File(relativePath)
            candidates.add(if (direct.isAbsolute) direct else File(cueDirectory, relativePath))
        }
        if (cueDirectory != null) {
            candidates.add(File(cueDirectory, fileName))
            try {
                val normalizedTarget = normalizeName(fileName)
                cueDirectory.listFiles()?.firstOrNull { it.isFile && normalizeName(it.name) == normalizedTarget }
                    ?.let { candidates.add(it) }
            } catch (_: Exception) {
            }
        }
        val seen = HashSet<String>()
        for (candidate in candidates) {
            val key = try {
                candidate.canonicalPath
            } catch (_: Exception) {
                candidate.absolutePath
            }
            if (!seen.add(key)) continue
            val readable = try {
                candidate.isFile && candidate.canRead()
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }
            if (!readable) continue
            val size = try {
                candidate.length()
            } catch (_: SecurityException) {
                -1L
            } catch (_: Exception) {
                -1L
            }
            if (size <= 0L) continue
            if (raw && size % BYTES_PER_FRAME != 0L) continue
            val modified = try {
                candidate.lastModified()
            } catch (_: Exception) {
                0L
            }
            if (raw) {
                return ResolvedImage(
                    binUri = Uri.fromFile(candidate),
                    binSize = size,
                    totalFrames = size / BYTES_PER_FRAME,
                    lastModified = modified,
                    pcmDataOffset = 0L,
                    imagePath = candidate.absolutePath
                )
            }
            val waveInfo = try {
                FileInputStream(candidate).use { input -> CueWaveHeader.probe(input, size) }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to probe WAVE header ${candidate.absolutePath}", e)
                null
            } ?: continue
            return ResolvedImage(
                binUri = Uri.fromFile(candidate),
                binSize = size,
                totalFrames = waveInfo.totalFrames,
                lastModified = modified,
                pcmDataOffset = waveInfo.dataOffset,
                imagePath = candidate.absolutePath
            )
        }
        return null
    }

    // ---- Shared track building ----------------------------------------------

    private fun addSheetRecords(
        context: Context,
        cueUri: String,
        cueDisplayName: String,
        cueLastModified: Long,
        sourceKind: String,
        path: String?,
        sheet: CueSheet,
        resolveImage: (CueTrack) -> ResolvedImage?,
        previous: Map<String, CueTrackRecord>,
        usedSongIds: MutableSet<String>,
        records: MutableList<CueTrackRecord>
    ) {
        val tracks = sheet.tracks
        if (tracks.isEmpty()) return
        val cueBaseName = if (cueDisplayName.lowercase(Locale.ROOT).endsWith(".cue")) {
            cueDisplayName.substring(0, cueDisplayName.length - 4)
        } else {
            cueDisplayName
        }.trim().ifEmpty { "CD Image" }
        val albumTitle = sheet.title?.takeIf { it.isNotBlank() } ?: cueBaseName
        val albumArtist = sheet.performer?.takeIf { it.isNotBlank() }
            ?: tracks.firstNotNullOfOrNull { track -> track.performer?.takeIf { it.isNotBlank() } }
        val albumId = albumIdForCue(cueUri)
        val fileKeyOf: (CueTrack) -> String = { track -> normalizeFileKey(track.filePath) }

        for (index in tracks.indices) {
            val track = tracks[index]
            if (!track.type.equals("AUDIO", ignoreCase = true)) continue
            val image = resolveImage(track) ?: continue
            val startFrame = track.index01Frames
            if (startFrame < 0L || startFrame >= image.totalFrames) continue
            val fileKey = fileKeyOf(track)
            var endFrame = image.totalFrames
            for (nextIndex in index + 1 until tracks.size) {
                val next = tracks[nextIndex]
                if (fileKeyOf(next) != fileKey) continue
                if (next.index01Frames > startFrame) {
                    endFrame = minOf(endFrame, next.index01Frames)
                    break
                }
            }
            endFrame = minOf(endFrame, image.totalFrames)
            if (endFrame <= startFrame) continue

            val durationMs = CueFrames.framesToMillis(endFrame - startFrame)
            if (durationMs <= 0L) continue
            val binUriString = image.binUri.toString()
            val songId = allocateSongId(usedSongIds, binUriString, track.number, startFrame, cueUri)
            val existing = previous[songId]
            val lastModified = maxOf(cueLastModified, image.lastModified).takeIf { it > 0L } ?: 0L
            val now = System.currentTimeMillis()
            val dateAdded = existing?.dateAdded?.takeIf { it > 0L }
                ?: lastModified.takeIf { it > 0L }
                ?: now
            val dateModified = lastModified.takeIf { it > 0L }
                ?: existing?.dateModified?.takeIf { it > 0L }
                ?: dateAdded
            val title = track.title?.takeIf { it.isNotBlank() }
                ?: String.format(Locale.ROOT, "%s - Track %02d", albumTitle, track.number)
            val artist = track.performer?.takeIf { it.isNotBlank() }
                ?: albumArtist
                ?: "Unknown Artist"
            val genre = (track.genre ?: sheet.genre)?.takeIf { it.isNotBlank() }
            val year = parseYear(track.date ?: sheet.date)
            records.add(
                CueTrackRecord(
                    songId = songId,
                    cueUri = cueUri,
                    binUri = binUriString,
                    binSize = image.binSize,
                    startFrame = startFrame,
                    endFrame = endFrame,
                    trackNumber = track.number,
                    title = title,
                    artist = artist,
                    album = albumTitle,
                    albumArtist = albumArtist,
                    albumId = albumId,
                    durationMs = durationMs,
                    genre = genre,
                    year = year,
                    cueTitle = sheet.title,
                    cuePerformer = sheet.performer,
                    sourceKind = sourceKind,
                    path = path,
                    dateAdded = dateAdded,
                    dateModified = dateModified,
                    pcmDataOffset = image.pcmDataOffset,
                    imagePath = image.imagePath
                )
            )
        }
    }

    private fun allocateSongId(
        usedSongIds: MutableSet<String>,
        binUriString: String,
        trackNumber: Int,
        startFrame: Long,
        cueUri: String
    ): String {
        val base = String.format(Locale.ROOT, "cue_%08x_%02d", binUriString.hashCode(), trackNumber)
        val candidates = listOf(
            base,
            "${base}_${startFrame.toString(16)}",
            "${base}_${startFrame.toString(16)}_${Integer.toHexString(cueUri.hashCode())}"
        )
        for (candidate in candidates) {
            if (usedSongIds.add(candidate)) return candidate
        }
        var suffix = 2
        while (true) {
            val candidate = "${base}_${startFrame.toString(16)}_$suffix"
            if (usedSongIds.add(candidate)) return candidate
            suffix++
        }
    }

    private fun albumIdForCue(cueUri: String): String = "cue_album_" + Integer.toHexString(cueUri.hashCode())

    private fun parseYear(date: String?): Int? {
        if (date.isNullOrBlank()) return null
        val match = yearRegex.find(date) ?: return null
        return match.value.toIntOrNull()
    }

    private fun isRawCddaType(fileType: String): Boolean {
        val normalized = fileType.trim().uppercase(Locale.ROOT)
        return normalized == "BINARY" || normalized == "MOTOROLA" || normalized == "INTEL"
    }

    private fun isWaveType(fileType: String): Boolean {
        val normalized = fileType.trim().uppercase(Locale.ROOT)
        return normalized == "WAVE" || normalized == "WAV"
    }

    private fun normalizeName(name: String): String =
        Normalizer.normalize(name.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

    private fun basenameOf(path: String): String =
        path.trim().replace('\\', '/').substringAfterLast('/').trim()

    private fun normalizeFileKey(path: String): String =
        path.trim().replace('\\', '/').lowercase(Locale.ROOT)

    private data class DocNode(
        val documentId: String,
        val displayName: String,
        val mimeType: String,
        val size: Long,
        val lastModified: Long,
        val parentDocId: String,
        val documentUri: Uri,
        val relativePath: String
    )

    private data class ResolvedImage(
        val binUri: Uri,
        val binSize: Long,
        val totalFrames: Long,
        val lastModified: Long,
        val pcmDataOffset: Long = 0L,
        val imagePath: String? = null
    )
}
