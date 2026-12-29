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
import kotlin.test.assertContains
import kotlin.test.assertEquals

/*
 * Collection literals are only exercised through string sources: ktlint cannot parse them,
 * and compiling the module with -Xcollection-literals would mark published classes as pre-release.
 */
@OptIn(ExperimentalCompilerApi::class)
class CollectionLiteralsTest {

    @Test
    fun `collection literal syntax is generated for Set, List, and Array`() {
        val source = SourceFile.kotlin(
            name = "MySealedClass.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |import fr.smarquis.sealed.SealedObjectInstances.RawType.Array
                |import fr.smarquis.sealed.SealedObjectInstances.RawType.List
                |import fr.smarquis.sealed.SealedObjectInstances.RawType.Set
                |
                |@SealedObjectInstances(name = "asSet", rawType = Set, collectionLiteral = true)
                |@SealedObjectInstances(name = "asList", rawType = List, collectionLiteral = true)
                |@SealedObjectInstances(name = "asArray", rawType = Array, collectionLiteral = true)
                |sealed class MySealedClass {
                |    data object First : MySealedClass()
                |    data object Second : MySealedClass()
                |}
            """.trimMargin(),
        )
        val main = SourceFile.kotlin(
            name = "Main.kt",
            contents = """
                |fun main() {
                |    check(MySealedClass::class.asSet() == setOf(MySealedClass.First, MySealedClass.Second))
                |    check(MySealedClass::class.asList() == listOf(MySealedClass.First, MySealedClass.Second))
                |    check(MySealedClass::class.asArray().contentEquals(arrayOf(MySealedClass.First, MySealedClass.Second)))
                |}
            """.trimMargin(),
        )

        val result = compile(source, main) {
            kotlincArguments += "-Xcollection-literals"
        }
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals(
            // language=kotlin
            expected = """
                import kotlin.Array
                import kotlin.collections.List
                import kotlin.collections.Set
                import kotlin.reflect.KClass

                /**
                 * @return [Set] of sealed object instances of type [MySealedClass].
                 */
                public fun KClass<MySealedClass>.asSet(): Set<MySealedClass> = [MySealedClass.First, MySealedClass.Second]

                /**
                 * @return [List] of sealed object instances of type [MySealedClass].
                 */
                public fun KClass<MySealedClass>.asList(): List<MySealedClass> = [MySealedClass.First, MySealedClass.Second]

                /**
                 * @return [Array] of sealed object instances of type [MySealedClass].
                 */
                public fun KClass<MySealedClass>.asArray(): Array<MySealedClass> = [MySealedClass.First, MySealedClass.Second]

            """.trimIndent(),
            actual = result.resolve("MySealedClass\$sealedObjectInstances.kt").readText(),
        )
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }

    @Test
    fun `empty collection literal and companion extension work together`() {
        val source = SourceFile.kotlin(
            name = "EmptySealed.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |
                |@SealedObjectInstances(companionExtension = true, collectionLiteral = true)
                |sealed class EmptySealed
            """.trimMargin(),
        )
        val main = SourceFile.kotlin(
            name = "Main.kt",
            contents = """
                |fun main() {
                |    check(EmptySealed.sealedObjectInstances().isEmpty())
                |}
            """.trimMargin(),
        )

        val result = compile(source, main) {
            kotlincArguments += "-Xcollection-literals"
        }
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals(
            // language=kotlin
            expected = """
                import kotlin.collections.Set

                /**
                 * @return [Set] of sealed object instances of type [EmptySealed].
                 */
                public companion fun EmptySealed.sealedObjectInstances(): Set<EmptySealed> = []

            """.trimIndent(),
            actual = result.resolve("EmptySealed\$sealedObjectInstances.kt").readText(),
        )
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }

    @Test
    fun `collection literal with omitted return type works for List`() {
        val source = SourceFile.kotlin(
            name = "MyListSealed.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |import fr.smarquis.sealed.SealedObjectInstances.RawType.List
                |
                |@SealedObjectInstances(rawType = List, returnType = false, collectionLiteral = true)
                |sealed class MyListSealed {
                |    data object Only : MyListSealed()
                |}
            """.trimMargin(),
        )
        val main = SourceFile.kotlin(
            name = "Main.kt",
            contents = """
                |fun main() {
                |    val list: List<MyListSealed> = MyListSealed::class.sealedObjectInstances()
                |    check(list == listOf(MyListSealed.Only))
                |}
            """.trimMargin(),
        )

        val result = compile(source, main) {
            kotlincArguments += "-Xcollection-literals"
        }
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals(
            // language=kotlin
            expected = """
                import kotlin.reflect.KClass

                /**
                 * @return [kotlin.collections.List] of sealed object instances of type [MyListSealed].
                 */
                public fun KClass<MyListSealed>.sealedObjectInstances() = [MyListSealed.Only]

            """.trimIndent(),
            actual = result.resolve("MyListSealed\$sealedObjectInstances.kt").readText(),
        )
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }

    @Test
    fun `collection literal with omitted return type fails for non-List rawType`() {
        val source = SourceFile.kotlin(
            name = "MySetSealed.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |
                |@SealedObjectInstances(returnType = false, collectionLiteral = true)
                |sealed class MySetSealed {
                |    data object Only : MySetSealed()
                |}
            """.trimMargin(),
        )

        val result = compile(source) {
            kotlincArguments += "-Xcollection-literals"
        }
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode)
        assertContains(
            charSequence = result.messages,
            other = "Cannot omit [returnType] when [collectionLiteral] is enabled for [Set]",
        )
    }

    @Test
    fun `collection literal works with generic sealed class`() {
        val source = SourceFile.kotlin(
            name = "MyGenericSealed.kt",
            contents = """
                |import fr.smarquis.sealed.SealedObjectInstances
                |
                |@SealedObjectInstances(collectionLiteral = true)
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
                |    val instances: Set<MyGenericSealed<Number>> = MyGenericSealed::class.sealedObjectInstances()
                |    check(instances == setOf(MyGenericSealed.IntInstance, MyGenericSealed.LongInstance))
                |}
            """.trimMargin(),
        )

        val result = compile(source, main) {
            kotlincArguments += "-Xcollection-literals"
        }
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        result.classLoader.loadClass("MainKt").getDeclaredMethod("main").invoke(null)
    }
}
