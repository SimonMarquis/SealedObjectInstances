/*
 * Copyright (C) 2026 Simon Marquis
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package fr.smarquis.sealed

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.compile
import com.tschuchort.compiletesting.resolve
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/*
 * The companion syntax is only exercised through string sources: ktlint cannot parse it,
 * and compiling the module with the experimental flag would mark published classes as pre-release.
 */
@OptIn(ExperimentalCompilerApi::class)
class CompanionExtensionsAndBlocksTest {

    @Test
    fun `companion blocks and companion extensions coexist with generated code`() {
        val source = SourceFile.kotlin(
            name = "MySealedClass.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |
                |companion fun MySealedClass.summary(): String = "summary"
                |companion val MySealedClass.description: String get() = "description"
                |
                |@SealedObjectInstances
                |sealed class MySealedClass {
                |    companion {
                |        val label: String get() = "label"
                |    }
                |    data object Object : MySealedClass()
                |}
            """.trimMargin(),
        )
        val main = SourceFile.kotlin(
            name = "Main.kt",
            contents = """
                |fun main() {
                |    check(MySealedClass::class.sealedObjectInstances() == setOf(MySealedClass.Object))
                |}
            """.trimMargin(),
        )

        val result = compile(source, main)
        assertEquals(ExitCode.OK, result.exitCode)
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }

    @Test
    fun `companion extension is generated when opted in even with a companion object`() {
        val source = SourceFile.kotlin(
            name = "MySealedClass.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |
                |@SealedObjectInstances(companionExtension = true)
                |sealed class MySealedClass {
                |    companion object;
                |    data object Object : MySealedClass()
                |}
            """.trimMargin(),
        )
        val main = SourceFile.kotlin(
            name = "Main.kt",
            contents = """
                |fun main() {
                |    check(MySealedClass.sealedObjectInstances() == setOf(MySealedClass.Object))
                |}
            """.trimMargin(),
        )

        val result = compile(source, main)
        assertEquals(ExitCode.OK, result.exitCode)
        assertEquals(
            // language=kotlin
            expected = """
                import kotlin.collections.Set
                import kotlin.collections.setOf

                /**
                 * @return [Set] of sealed object instances of type [MySealedClass].
                 */
                public companion fun MySealedClass.sealedObjectInstances(): Set<MySealedClass> = setOf(MySealedClass.Object)

            """.trimIndent(),
            actual = result.resolve("MySealedClass\$sealedObjectInstances.kt").readText(),
        )
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }

    @Test
    fun `companion extension works with generic sealed class`() {
        val source = SourceFile.kotlin(
            name = "MyGenericSealed.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |
                |@SealedObjectInstances(companionExtension = true)
                |sealed class MyGenericSealed<out T : Number> {
                |    data object IntInstance : MyGenericSealed<Int>()
                |    data object LongInstance : MyGenericSealed<Long>()
                |}
            """.trimMargin(),
        )
        val main = SourceFile.kotlin(
            name = "Main.kt",
            contents = """
                |fun main() {
                |    val instances: Set<MyGenericSealed<Number>> = MyGenericSealed.sealedObjectInstances()
                |    check(instances == setOf(MyGenericSealed.IntInstance, MyGenericSealed.LongInstance))
                |}
            """.trimMargin(),
        )

        val result = compile(source, main)
        assertEquals(ExitCode.OK, result.exitCode)
        assertEquals(
            // language=kotlin
            expected = """
                import kotlin.Number
                import kotlin.collections.Set
                import kotlin.collections.setOf

                /**
                 * @return [Set] of sealed object instances of type [MyGenericSealed].
                 */
                public companion fun MyGenericSealed.sealedObjectInstances(): Set<MyGenericSealed<Number>> = setOf(MyGenericSealed.IntInstance, MyGenericSealed.LongInstance)

            """.trimIndent(),
            actual = result.resolve("MyGenericSealed\$sealedObjectInstances.kt").readText(),
        )
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }
}
