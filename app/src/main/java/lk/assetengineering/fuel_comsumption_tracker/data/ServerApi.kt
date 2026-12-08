package lk.assetengineering.fuel_comsumption_tracker.data

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ServerError(message: String, val status: Int = 0) : IOException(message)

/** Plain HTTPS calls to the Asset Fuel server. Always called off the main thread. */
class ServerApi(private val baseUrl: String, private val token: String?) {

    private fun open(path: String, method: String, contentType: String?): HttpURLConnection {
        val url = URL(baseUrl.trimEnd('/') + "/api/v1/tablet" + path)
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Accept", "application/json")
        if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        return connection
    }

    private fun send(connection: HttpURLConnection, body: ByteArray?): JSONObject {
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) {
                val detail = try { JSONObject(text).optString("detail") } catch (error: Exception) { "" }
                throw ServerError(detail.ifEmpty { "The server answered $status" }, status)
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } catch (error: ServerError) {
            throw error
        } catch (error: IOException) {
            throw ServerError("No connection to the server")
        } finally {
            connection.disconnect()
        }
    }

    fun post(path: String, json: JSONObject): JSONObject =
        send(open(path, "POST", "application/json; charset=utf-8"), json.toString().toByteArray(Charsets.UTF_8))

    fun putJpeg(path: String, bytes: ByteArray): JSONObject = send(open(path, "PUT", "image/jpeg"), bytes)

    fun get(path: String): JSONObject = send(open(path, "GET", null), null)
}
