# Copyright 2026 the Spiral authors.
#
# SPDX-License-Identifier: AGPL-3.0-or-later

# R8's full mode strips the generic signature of a class that is not kept, and Retrofit reads the type argument of
# AgentPlatformResult from each operation, as it does with its own Response (see retrofit2.pro).
-keep,allowobfuscation,allowshrinking class io.element.android.libraries.agentplatform.api.AgentPlatformResult

# Read from the operations at run time: without Unauthenticated a token would be sent where none is taken, without
# OneShot a decision would lose its time limit.
-keepattributes RuntimeVisibleAnnotations, Signature
-keep,allowobfuscation @interface io.element.android.libraries.agentplatform.api.Operation { *; }
-keep,allowobfuscation @interface io.element.android.libraries.agentplatform.api.Unauthenticated
-keep,allowobfuscation @interface io.element.android.libraries.agentplatform.api.OneShot
-keep,allowobfuscation @interface io.element.android.libraries.agentplatform.api.NullableBody
-keepclassmembers,allowobfuscation interface * {
    @io.element.android.libraries.agentplatform.api.Operation <methods>;
}
