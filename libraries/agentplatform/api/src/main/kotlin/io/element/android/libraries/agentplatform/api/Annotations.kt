/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

/**
 * The operation's name in the spec's terms, e.g. `approvals.decide`: for the log, where the method's own name is obfuscated
 * in a release build.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Operation(val name: String)

/** An operation that takes no token: the client sends none, even when it has one. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Unauthenticated

/** The owner's decision on something waiting for them: given up on while the person still waits. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class OneShot

/** An operation whose success may come without a body, which is then `null`. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class NullableBody
