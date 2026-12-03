package ru.techcontrol.app

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Диагностика сетевого обмена без вывода ключей, ФИО и содержимого отчётов. */
internal object NetworkDiagnostics {
    fun <T> execute(client: OkHttpClient, request: Request, consume: (Response) -> T): T {
        val trace = Trace()
        try {
            return client.newBuilder().eventListener(trace).build()
                .newCall(request).execute().use { response ->
                    trace.mark("чтение и проверка ответа приложения")
                    consume(response)
                }
        } catch (error: Exception) {
            throw IOException(trace.describe(error), error)
        }
    }

    private class Trace : EventListener() {
        private val startedAt = System.nanoTime()
        @Volatile private var stage = "запуск HTTP-запроса"
        fun mark(value: String) { stage = value }
        private fun elapsedMs(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        fun describe(error: Exception): String =
            "Диагностика сети: этап «$stage», ${elapsedMs()} мс; " +
                "${error.javaClass.simpleName}: ${error.message ?: "без описания"}"

        override fun callStart(call: Call) { mark("подготовка соединения") }
        override fun dnsStart(call: Call, domainName: String) { mark("поиск DNS") }
        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { mark("подключение к серверу") }
        override fun secureConnectStart(call: Call) { mark("защищённое HTTPS-соединение") }
        override fun requestHeadersStart(call: Call) { mark("отправка HTTP-заголовков") }
        override fun requestBodyStart(call: Call) { mark("отправка тела запроса") }
        override fun responseHeadersStart(call: Call) { mark("ожидание заголовков ответа сервера") }
        override fun responseHeadersEnd(call: Call, response: Response) { mark("получение заголовков ответа") }
        override fun responseBodyStart(call: Call) { mark("чтение тела ответа сервера") }
        override fun responseBodyEnd(call: Call, byteCount: Long) { mark("обработка ответа приложением") }
        override fun callEnd(call: Call) { mark("HTTP-обмен завершён") }
        override fun callFailed(call: Call, ioe: IOException) { mark("сбой на этапе: $stage") }
    }
}
