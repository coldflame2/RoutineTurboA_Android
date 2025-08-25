package com.app.routineturboa.data.onedrive

import android.content.Context
import android.util.Log
import com.app.routineturboa.core.dbutils.DbConstants
import com.app.routineturboa.viewmodel.TasksViewModel
import com.microsoft.identity.client.IAuthenticationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
//
//suspend fun OLDdownloadFromOneDrive(
//    authResult: IAuthenticationResult,
//    context: Context
//) {
//    val TAG = "src downloadFromOneDrive"
//    Log.d(TAG, "Downloading from OneDrive")
//    val authProvider = OneDriveManager.MsalAuthProvider(authResult)
//    val oneDriveManager = OneDriveManager(authProvider)
//
//    // Get all the items in OneDrive account
//    val itemsInOneDrive = withContext(Dispatchers.IO) {
//        oneDriveManager.listFiles()
//    }
//
//    // Log all those items' names
//    itemsInOneDrive.forEach { onedriveItem ->
//        Log.d(TAG, "File name: ${onedriveItem.name}")
//    }
//
//    // Find the folder named "RoutineTurbo" in all those items
//    val routineTurboFolder = itemsInOneDrive.find { item ->
//        item.name == DbConstants.ONEDRIVE_FOLDER && item.folder != null // Check if it's a folder
//    }
//
//    // Inside the folder
//    if (routineTurboFolder != null) {
//        Log.d(TAG, "Found RoutineTurbo folder. Folder ID: ${routineTurboFolder.id}")
//
//        // List the files inside the "RoutineTurbo" folder
//        val filesInsideRoutineFolder = withContext(Dispatchers.IO) {
//            oneDriveManager.listFiles(routineTurboFolder.id)
//        }
//
//        // Log the files inside the folder
//        filesInsideRoutineFolder.forEach { file ->
//            Log.d(TAG, "File in RoutineTurbo folder: ${file.name}")
//        }
//
//        // Find the RoutineTurbo.db file in the folder
//        val routineTurboDbFile = filesInsideRoutineFolder.find { file ->
//            file.name == DbConstants.ONEDRIVE_DATABASE_FILE &&
//                    file.file != null
//        }
//
//        val routineTurboDbFileId = routineTurboDbFile?.id
//        val onedriveDestination = context.getDatabasePath("RoutineTurbo_PyQt6.db")
//
//        if (routineTurboDbFileId != null) {
//            Log.d(TAG, "${routineTurboDbFile.name} file found. File ID: $routineTurboDbFileId")
//            Log.d(TAG, "Attempting to download the ${routineTurboDbFile.name} file to ${onedriveDestination.absolutePath}")
//
//            // Download the file
//            withContext(Dispatchers.IO) {
//                val success = oneDriveManager.downloadFile(routineTurboDbFileId, onedriveDestination)
//
//                // Log the outcome of the download process
//                if (success) {
//                    Log.d(TAG, "file successfully downloaded to ${onedriveDestination.absolutePath}")
//                } else {
//                    Log.e(TAG, "Failed to download RoutineTurbo.db.")
//                }
//            }
//
//        } else {
//            // Handle the case where the RoutineTurbo.db file was not found in the folder
//            Log.e(TAG, "RoutineTurbo.db file not found in the RoutineTurbo folder")
//        }
//    } else {
//        Log.d(TAG, "RoutineTurbo folder not found")
//    }
//
//}
//
//
//suspend fun uploadToOneDrive(authResult: IAuthenticationResult, context: Context) {
//    val TAG = "src uploadToOneDrive"
//    Log.d(TAG, "Uploading to OneDrive")
//    val authProvider = OneDriveManager.MsalAuthProvider(authResult)
//    val oneDriveManager = OneDriveManager(authProvider)
//
//    val files = withContext(Dispatchers.IO) {
//        oneDriveManager.listFiles()
//    }
//
//    var routineTurboDir = files.find { it.name == "RoutineTurbo" && it.folder != null }
//
//    if (routineTurboDir == null) {
//        // Create RoutineTurbo folder if it doesn't exist
//        routineTurboDir = withContext(Dispatchers.IO) {
//            oneDriveManager.createFolder("RoutineTurbo")
//        }
//    }
//
//    if (routineTurboDir != null) {
//        routineTurboDir.id?.let { dirId ->
//            val localDbFile = context.getDatabasePath("RoutineTurbo.db")
//            withContext(Dispatchers.IO) {
//                oneDriveManager.uploadFile(dirId, "RoutineTurbo.db", localDbFile)
//            }
//        }
//    }
//
//    Log.d(TAG, "Finished uploading to OneDrive")
//}