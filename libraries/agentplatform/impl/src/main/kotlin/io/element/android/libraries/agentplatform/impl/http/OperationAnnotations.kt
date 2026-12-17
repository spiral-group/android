/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.impl.http

import io.element.android.libraries.agentplatform.api.Operation
import okhttp3.Request
import retrofit2.Invocation

/** The operation's name, which carries no ids, unlike its path. */
internal val Request.operationName: String?
    get() = tag(Invocation::class.java)?.method()?.getAnnotation(Operation::class.java)?.name

/** Whether the operation is marked with [A]. */
internal inline fun <reified A : Annotation> Request.isMarked(): Boolean =
    tag(Invocation::class.java)?.method()?.isAnnotationPresent(A::class.java) == true
