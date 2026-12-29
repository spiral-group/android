/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agentplatform.api.NullableBody
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import io.element.android.libraries.core.extensions.runCatchingExceptions
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.Request
import okio.Timeout
import retrofit2.Call
import retrofit2.CallAdapter
import retrofit2.Callback
import retrofit2.Response
import retrofit2.Retrofit
import java.io.IOException
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Lets an operation return an [AgentPlatformResult]: a success, or what went wrong as a value, with the problem body decoded.
 *
 * Retrofit sees a `suspend` function as one that returns a [Call] of its type, so this adapts `Call<AgentPlatformResult<T>>`.
 */
internal class AgentPlatformResultCallAdapterFactory(
    private val json: Json,
) : CallAdapter.Factory() {
    override fun get(returnType: Type, annotations: Array<out Annotation>, retrofit: Retrofit): CallAdapter<*, *>? {
        if (getRawType(returnType) != Call::class.java || returnType !is ParameterizedType) return null
        val resultType = getParameterUpperBound(0, returnType)
        if (getRawType(resultType) != AgentPlatformResult::class.java || resultType !is ParameterizedType) return null
        val bodyType = getParameterUpperBound(0, resultType)
        val emptyBody = when {
            getRawType(bodyType) == Unit::class.java -> EmptyBody.IsUnit
            annotations.any { it is NullableBody } -> EmptyBody.IsNull
            else -> EmptyBody.IsAnError
        }
        return Adapter<Any>(bodyType, emptyBody, json)
    }

    private class Adapter<T : Any>(
        private val bodyType: Type,
        private val emptyBody: EmptyBody,
        private val json: Json,
    ) : CallAdapter<T, Call<AgentPlatformResult<T?>>> {
        override fun responseType(): Type = bodyType

        override fun adapt(call: Call<T>): Call<AgentPlatformResult<T?>> = ResultCall(call, emptyBody, json)
    }
}

/** What a success without a body means for the operation. */
private enum class EmptyBody { IsUnit, IsNull, IsAnError }

private class ResultCall<T : Any>(
    private val delegate: Call<T>,
    private val emptyBody: EmptyBody,
    private val json: Json,
) : Call<AgentPlatformResult<T?>> {
    override fun enqueue(callback: Callback<AgentPlatformResult<T?>>) {
        delegate.enqueue(object : Callback<T> {
            override fun onResponse(call: Call<T>, response: Response<T>) {
                callback.onResponse(this@ResultCall, Response.success(response.toResult()))
            }

            override fun onFailure(call: Call<T>, t: Throwable) {
                if (t is Exception) {
                    callback.onResponse(this@ResultCall, Response.success(AgentPlatformResult.Failure(t.toError())))
                } else {
                    callback.onFailure(this@ResultCall, t)
                }
            }
        })
    }

    override fun execute(): Response<AgentPlatformResult<T?>> {
        val result = try {
            delegate.execute().toResult()
        } catch (e: Exception) {
            AgentPlatformResult.Failure(e.toError())
        }
        return Response.success(result)
    }

    private fun Response<T>.toResult(): AgentPlatformResult<T?> {
        if (!isSuccessful) return AgentPlatformResult.Failure(toHttpError())
        val body = body()
        @Suppress("UNCHECKED_CAST")
        return when {
            body != null -> AgentPlatformResult.Success(body, code())
            emptyBody == EmptyBody.IsUnit -> AgentPlatformResult.Success(Unit as T, code())
            emptyBody == EmptyBody.IsNull -> AgentPlatformResult.Success(null, code())
            else -> AgentPlatformResult.Failure(AgentPlatformError.Decoding("no body"))
        }
    }

    private fun Response<T>.toHttpError(): AgentPlatformError.Http {
        // In memory already, whole (ErrorBodyInterceptor and Retrofit)
        val errorBody = errorBody()
        val text = errorBody?.string().orEmpty()
        return AgentPlatformError.Http(
            status = code(),
            problem = errorBody?.contentType()?.let { readProblem(it, text) },
            retryAfter = headers()["Retry-After"]?.toDelay(),
            body = text,
        )
    }

    /** `null` when the body is not a problem, as a proxy's page. The status stands either way. */
    private fun readProblem(type: MediaType, body: String): ProblemDetails? {
        if (!type.subtype.contains("json")) return null
        return try {
            json.decodeFromString(ProblemDetails.serializer(), body)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun Exception.toError(): AgentPlatformError {
        // A request that could not be made has none to ask.
        val request = runCatchingExceptions { delegate.request() }.getOrNull()
        // Without a tracker nothing is known of a request that was made, and the careful answer is that it may have been sent.
        val mayHaveBeenSent = request != null && request.sendTracker?.mayHaveBeenSent != false
        val causeName = javaClass.simpleName
        return when {
            this is NoPlatformException -> AgentPlatformError.NoPlatform()
            request == null -> AgentPlatformError.InvalidRequest(causeName)
            this is IOException -> AgentPlatformError.Network(causeName, mayHaveBeenSent)
            // An answer arrived, so this came of reading it.
            request.sendTracker?.isAnswered == true -> AgentPlatformError.Decoding(causeName)
            else -> AgentPlatformError.Network(causeName, mayHaveBeenSent)
        }
    }

    override fun clone(): Call<AgentPlatformResult<T?>> = ResultCall(delegate.clone(), emptyBody, json)

    override fun isExecuted(): Boolean = delegate.isExecuted

    override fun cancel() = delegate.cancel()

    override fun isCanceled(): Boolean = delegate.isCanceled

    override fun request(): Request = delegate.request()

    override fun timeout(): Timeout = delegate.timeout()
}

/** An HTTP date, or anything else that is not whole seconds, is dropped: the caller then waits its own time. */
private fun String.toDelay(): Duration? = trim().toLongOrNull()?.takeIf { it >= 0 }?.seconds
