package com.localflow.android.data.platform

import android.content.Context
import android.net.Uri
import android.util.Log
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Storage Access Framework read/write for configuration bundles and log exports. */
@Singleton
class ConfigBundleStoreImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : ConfigBundleStore {
    override suspend fun writeText(uri: Uri, text: String): EngineResult<Unit> = withContext(io) {
        try {
            val resolver = context.contentResolver
            val stream = resolver.openOutputStream(uri, "wt")
                ?: return@withContext EngineResult.Failure(
                    LocalFlowError.Storage("The selected destination could not be opened for writing."),
                )
            stream.use { output ->
                output.write(text.toByteArray(Charsets.UTF_8))
                output.flush()
            }
            EngineResult.Success(Unit)
        } catch (error: SecurityException) {
            Log.w(TAG, "Write permission denied", error)
            EngineResult.Failure(LocalFlowError.Permission("LocalFlow does not have permission to write the selected file."))
        } catch (error: IOException) {
            Log.w(TAG, "Could not write selected file", error)
            EngineResult.Failure(LocalFlowError.Storage("Could not write the selected file.", error.message))
        } catch (error: Exception) {
            Log.w(TAG, "Could not write selected file", error)
            EngineResult.Failure(LocalFlowError.Storage("Could not write the selected file.", error.message))
        }
    }

    override suspend fun readText(uri: Uri, maxBytes: Int): EngineResult<String> = withContext(io) {
        try {
            val resolver = context.contentResolver
            val stream = resolver.openInputStream(uri)
                ?: return@withContext EngineResult.Failure(
                    LocalFlowError.Storage("The selected file could not be opened."),
                )
            val text = stream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        return@withContext EngineResult.Failure(
                            LocalFlowError.Validation(
                                "The selected file is larger than ${maxBytes / (1024 * 1024)} MiB. Choose a smaller LocalFlow bundle.",
                                field = "file",
                            ),
                        )
                    }
                    output.write(buffer, 0, read)
                }
                output.toString("UTF-8")
            }
            EngineResult.Success(text)
        } catch (error: SecurityException) {
            Log.w(TAG, "Read permission denied", error)
            EngineResult.Failure(LocalFlowError.Permission("LocalFlow does not have permission to read the selected file."))
        } catch (error: IOException) {
            Log.w(TAG, "Could not read selected file", error)
            EngineResult.Failure(LocalFlowError.Storage("Could not read the selected file.", error.message))
        } catch (error: Exception) {
            Log.w(TAG, "Could not read selected file", error)
            EngineResult.Failure(LocalFlowError.Storage("Could not read the selected file.", error.message))
        }
    }

    private companion object {
        const val TAG = "LocalFlowBundle"
    }
}
