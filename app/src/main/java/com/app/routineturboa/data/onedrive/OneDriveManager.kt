package com.app.routineturboa.data.onedrive

import android.content.Context
import android.util.Log
import com.app.routineturboa.core.dbutils.DbConstants
import com.microsoft.graph.authentication.IAuthenticationProvider
import com.microsoft.graph.models.DriveItem
import com.microsoft.graph.requests.GraphServiceClient
import com.microsoft.identity.client.IAuthenticationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.concurrent.CompletableFuture

class OneDriveManager(private val authProvider: IAuthenticationProvider) {

    private val TAG = "src OneDriveManager"

    private val graphClient = GraphServiceClient.builder()
        .authenticationProvider(authProvider)
        .buildClient()


    // Add to OneDriveManager:

    private fun sameBaseWalName(localDb: File) = File(localDb.parentFile, localDb.name + "-wal")
    private fun sameBaseShmName(localDb: File) = File(localDb.parentFile, localDb.name + "-shm")

    private fun expectedWalNameOnDrive(baseDbName: String) = "$baseDbName-wal"
    private fun expectedShmNameOnDrive(baseDbName: String) = "$baseDbName-shm"


    /**
     * Download the OneDrive database file from the RoutineTurbo folder
     * into the app's databases directory, returning the local File on success,
     * or null on failure.
     *
     * - Looks for a folder named DbConstants.ONEDRIVE_FOLDER
     * - Inside it, looks for DbConstants.ONEDRIVE_DATABASE_FILE
     * - Saves locally as "RoutineTurbo_PyQt6.db" (edit LOCAL_DB_NAME if you want)
     */
    suspend fun downloadFromOneDrive(context: Context): File? {
        Log.d(TAG, "Downloading from OneDrive")

        // 1) List root items
        val itemsInOneDrive = withContext(Dispatchers.IO) { listFiles() }
        itemsInOneDrive.forEach { Log.d(TAG, "File name: ${it.name}") }

        // 2) Find the RoutineTurbo folder
        val routineTurboFolder = itemsInOneDrive.firstOrNull { item ->
            item.name == DbConstants.ONEDRIVE_FOLDER && item.folder != null
        } ?: run {
            Log.d(TAG, "RoutineTurbo folder not found")
            return null
        }

        Log.d(TAG, "Found RoutineTurbo folder. Folder ID: ${routineTurboFolder.id}")

        // 3) List files inside that folder
        val filesInsideRoutineFolder = withContext(Dispatchers.IO) {
            listFiles(routineTurboFolder.id)
        }
        filesInsideRoutineFolder.forEach { Log.d(TAG, "File in RoutineTurbo folder: ${it.name}") }

        // 4) Find the DB file
        val routineTurboDbItem = filesInsideRoutineFolder.firstOrNull { file ->
            file.name == DbConstants.ONEDRIVE_DATABASE_FILE && file.file != null
        } ?: run {
            Log.e(TAG, "${DbConstants.ONEDRIVE_DATABASE_FILE} not found in the ${DbConstants.ONEDRIVE_FOLDER} folder")
            return null
        }

        val driveItemId = routineTurboDbItem.id
        if (driveItemId == null) {
            Log.e(TAG, "DB item's id is null; cannot download.")
            return null
        }

        // 5) Local destination (single source of truth for the local filename)
        val destination = getLocalDbDestination(context)
        destination.parentFile?.mkdirs()

        Log.d(TAG, "Attempting to download ${routineTurboDbItem.name} (id=$driveItemId) to ${destination.absolutePath}")

        // 6) Download
        val success = withContext(Dispatchers.IO) {
            downloadFile(driveItemId, destination)
        }

        return if (success) {

            // after you computed `destination` and downloaded the main DB successfully:

// Try to download the WAL/SHM siblings if they exist in the same OneDrive folder
            val baseName = routineTurboDbItem.name // e.g., "RoutineTurbo_PyQt6.db"
            val walOnDrive = filesInsideRoutineFolder.firstOrNull { it.name == expectedWalNameOnDrive(
                baseName.toString()
            ) }
            val shmOnDrive = filesInsideRoutineFolder.firstOrNull { it.name == expectedShmNameOnDrive(
                baseName.toString()
            ) }

            walOnDrive?.id?.let { walId ->
                val walLocal = sameBaseWalName(destination)
                Log.d(TAG, "Found WAL on OneDrive. Downloading ${walOnDrive.name} to ${walLocal.absolutePath}")
                withContext(Dispatchers.IO) { downloadFile(walId, walLocal) }
            }

            shmOnDrive?.id?.let { shmId ->
                val shmLocal = sameBaseShmName(destination)
                Log.d(TAG, "Found SHM on OneDrive. Downloading ${shmOnDrive.name} to ${shmLocal.absolutePath}")
                withContext(Dispatchers.IO) { downloadFile(shmId, shmLocal) }
            }


            Log.d(TAG, "File successfully downloaded to ${destination.absolutePath}")
            destination
        } else {
            Log.e(TAG, "Failed to download ${routineTurboDbItem.name}.")
            null
        }
    }

    // --- Helpers / lower-level ops ---

    private fun getLocalDbDestination(context: Context): File {
        // Change this if you want a different local name or move it to DbConstants
        val LOCAL_DB_NAME = "RoutineTurbo_PyQt6.db"
        return context.getDatabasePath(LOCAL_DB_NAME)
    }

    fun listFiles(driveItemId: String? = null): List<DriveItem> {
        Log.d(TAG, "Listing files for drive item ID: $driveItemId")
        val request = if (driveItemId == null) {
            graphClient.me().drive().root().children().buildRequest()
        } else {
            graphClient.me().drive().items(driveItemId).children().buildRequest()
        }

        val files = request.get()?.currentPage ?: emptyList()
        Log.d(TAG, "Found ${files.size} files")
        return files
    }

    fun downloadFile(driveItemId: String, destinationFile: File): Boolean {
        Log.d(TAG, "Downloading file with ID: $driveItemId to ${destinationFile.absolutePath}")
        val request = graphClient.me().drive().items(driveItemId).content().buildRequest()

        return try {
            val inputStream = request.get()
            if (inputStream != null) {
                FileOutputStream(destinationFile).use { out ->
                    inputStream.copyTo(out)
                }
                Log.d(TAG, "File downloaded successfully")
                getLastModifiedTime(driveItemId) // optional logs
                getItemDetails(driveItemId)      // optional logs
                true
            } else {
                Log.e(TAG, "Failed to download file: input stream is null")
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading file: $e")
            e.printStackTrace()
            false
        }
    }

    fun createFolder(folderName: String): DriveItem? {
        Log.d(TAG, "Creating folder with name: $folderName")
        val driveItem = DriveItem().apply {
            name = folderName
            folder = com.microsoft.graph.models.Folder()
        }

        return try {
            val result = graphClient.me().drive().root().children()
                .buildRequest()
                .post(driveItem)
            Log.d(TAG, "Folder created successfully with ID: ${result.id}")
            result
        } catch (e: Exception) {
            Log.e(TAG, "Error creating folder: ${e.message}")
            e.printStackTrace()
            null
        }
    }

    fun uploadFile(parentFolderId: String, fileName: String, file: File): DriveItem? {
        Log.d(TAG, "Uploading file: ${file.absolutePath} to folder: $parentFolderId")
        return try {
            val bytes = file.readBytes()
            val result = graphClient.me().drive().items(parentFolderId)
                .children(fileName)
                .content()
                .buildRequest()
                .put(bytes)
            if (result != null) Log.d(TAG, "File uploaded successfully with ID: ${result.id}")
            result
        } catch (e: Exception) {
            Log.e(TAG, "Error uploading file: ${e.message}")
            e.printStackTrace()
            null
        }
    }

    fun getLastModifiedTime(itemId: String): String {
        Log.d(TAG, "Fetching last modified time for item with ID: $itemId")
        return try {
            val item = graphClient.me().drive().items(itemId).buildRequest().get()
            val dt = item?.lastModifiedDateTime
            if (dt != null) {
                val result = "Last Modified Time: $dt"
                Log.d(TAG, result)
                result
            } else {
                Log.e(TAG, "No last modified time found for this item.")
                "No last modified time available"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching last modified time: ${e.message}")
            e.printStackTrace()
            "Error fetching last modified time"
        }
    }

    // For dev/debugging/testing
    fun getItemDetails(itemId: String): String {
        Log.d(TAG, "Getting details for item with ID: $itemId")
        return try {
            val item = graphClient.me().drive().items(itemId).buildRequest().get()
            val details = "Name: ${item?.name}\n" +
                    "Type: ${item?.folder?.let { "Folder" } ?: "File"}\n" +
                    "Size: ${item?.size} bytes"
            Log.d(TAG, details)
            details
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching item details: ${e.message}")
            e.printStackTrace()
            "Error fetching details"
        }
    }

    /**
     * Factory: build a OneDriveManager from an MSAL auth result (if that's your flow).
     */
    companion object {
        fun fromAuthResult(result: IAuthenticationResult): OneDriveManager {
            return OneDriveManager(MsalAuthProvider(result))
        }
    }

    class MsalAuthProvider(
        private val authenticationResult: IAuthenticationResult
    ) : IAuthenticationProvider {
        override fun getAuthorizationTokenAsync(requestUrl: URL): CompletableFuture<String> {
            return CompletableFuture.completedFuture(authenticationResult.accessToken)
        }
    }
}
