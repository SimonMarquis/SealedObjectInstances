/*
 * Copyright (C) 2023 Simon Marquis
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

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getAnnotationsByType
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Modifier.SEALED
import com.google.devtools.ksp.symbol.Variance.CONTRAVARIANT
import com.google.devtools.ksp.symbol.Variance.COVARIANT
import com.google.devtools.ksp.symbol.Variance.INVARIANT
import com.google.devtools.ksp.symbol.Visibility.INTERNAL
import com.google.devtools.ksp.symbol.Visibility.JAVA_PACKAGE
import com.google.devtools.ksp.symbol.Visibility.LOCAL
import com.google.devtools.ksp.symbol.Visibility.PRIVATE
import com.google.devtools.ksp.symbol.Visibility.PROTECTED
import com.google.devtools.ksp.symbol.Visibility.PUBLIC
import com.squareup.kotlinpoet.ANY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.ExperimentalKotlinPoetApi
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.WildcardTypeName
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.joinToCode
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.toTypeParameterResolver
import com.squareup.kotlinpoet.ksp.writeTo
import fr.smarquis.sealed.SealedObjectInstances.RawType
import fr.smarquis.sealed.SealedObjectInstances.Visibility
import fr.smarquis.sealed.SealedObjectInstances.Visibility.Internal
import fr.smarquis.sealed.SealedObjectInstances.Visibility.Private
import fr.smarquis.sealed.SealedObjectInstances.Visibility.Public
import fr.smarquis.sealed.SealedObjectInstances.Visibility.Unspecified
import fr.smarquis.sealed.SealedObjectInstancesDataClass.Companion.toDataClass
import kotlin.reflect.KClass
import kotlin.text.Typography.ellipsis
import com.google.devtools.ksp.symbol.Variance.STAR as KspStar

internal class SealedObjectInstancesProcessor(private val environment: SymbolProcessorEnvironment) : SymbolProcessor {

    override fun process(resolver: Resolver): List<KSAnnotated> {
        resolver.getSymbolsWithAnnotation(SealedObjectInstances::class.qualifiedName!!)
            .filterIsInstance<KSClassDeclaration>()
            .groupBy { it.sealedClass() }
            .filterNotNullValues()
            .mapValues { it.annotations() }
            .forEach { it.process() }
        return emptyList()
    }

    /**
     * @return the corresponding sealed class declaration for the [this] declaration.
     */
    private fun KSClassDeclaration.sealedClass() = when {
        SEALED in modifiers -> this

        isCompanionObject -> parentDeclaration as KSClassDeclaration

        else -> environment.logger.error(
            message = "Failed to find a corresponding sealed class!",
            symbol = this,
        ).let { null }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <K : Any, V> Map<K?, V>.filterNotNullValues(): Map<K, V> = filterKeys { it != null } as Map<K, V>

    /**
     * @return the [List] of [SealedObjectInstances] annotations for [this] entry.
     */
    @OptIn(KspExperimental::class)
    private fun Map.Entry<KSClassDeclaration, List<KSClassDeclaration>>.annotations() = value
        .flatMap { it.getAnnotationsByType(SealedObjectInstances::class) }
        .distinctBy { it.toDataClass() }
        .also {
            if (it.size == it.distinctBy(SealedObjectInstances::name).size) return@also
            environment.logger.error(
                message = "Duplicated names: ${it.groupingBy(SealedObjectInstances::name).eachCount()}",
                symbol = key,
            )
        }

    private fun Map.Entry<KSClassDeclaration, List<SealedObjectInstances>>.process() {
        val sealedInstances = key.sealedObjectInstances()
        val companion = key.companionOrNull()
        val packageName = key.containingFile!!.packageName.asString()
        val omittedReturnType = ClassName(packageName, OMITTED_RETURN_TYPE_NAME)
        value.groupBy { it.fileName.takeUnless(String::isBlank) }
            .forEach { (customFileName, annotations) ->
                val fileName = customFileName ?: "${key.simpleName.asString()}\$sealedObjectInstances"
                val fileSpec = FileSpec.builder(
                    packageName = packageName,
                    fileName = fileName,
                ).apply {
                    annotations.forEach { annotation ->
                        buildFunctions(key, sealedInstances, companion, annotation, omittedReturnType)
                            .forEach(::addFunction)
                    }
                }.build()
                key.write(
                    fileSpec = fileSpec,
                    sealedInstances = sealedInstances,
                    hasOmittedReturnType = annotations.any { !it.returnType },
                )
            }
    }

    private fun KSClassDeclaration.write(
        fileSpec: FileSpec,
        sealedInstances: Set<KSClassDeclaration>,
        hasOmittedReturnType: Boolean,
    ) = runCatching {
        val dependencies = Dependencies(
            aggregating = true,
            sources = sealedInstances.map { it.containingFile!! }.plus(containingFile!!).toTypedArray(),
        )
        if (hasOmittedReturnType) {
            val content = buildString { fileSpec.writeTo(this) }
                .replace(": $OMITTED_RETURN_TYPE_NAME", "")
            check(!content.contains(OMITTED_RETURN_TYPE_NAME)) { "Failed to strip omitted return type placeholder." }
            environment.codeGenerator.createNewFile(
                dependencies = dependencies,
                packageName = fileSpec.packageName,
                fileName = fileSpec.name,
            ).writer().use { it.write(content) }
        } else {
            fileSpec.writeTo(
                codeGenerator = environment.codeGenerator,
                dependencies = dependencies,
            )
        }
    }.onFailure {
        when (it) {
            is FileAlreadyExistsException -> environment.logger.error(
                message = "Duplicated file detected! You can override the generated file name with @${SealedObjectInstances::class.simpleName}(${SealedObjectInstances::fileName.name}=\"$ellipsis\")",
                symbol = this,
            )
        }
    }.getOrThrow()

    private fun buildFunctions(
        sealed: KSClassDeclaration,
        sealedInstances: Set<KSClassDeclaration>,
        companion: KSClassDeclaration?,
        annotation: SealedObjectInstances,
        omittedReturnType: ClassName,
    ): List<FunSpec> {
        val visibility = sealed.getVisibility(annotation)
        val sealedClassName = sealed.toClassName()
        val methodName = annotation.name.takeUnless(String::isEmpty) ?: return emptyList()
        val rawClassName = annotation.rawType.className()
        val returnType = if (annotation.returnType) {
            rawClassName.parameterizedBy(sealed.returnTypeName(sealedClassName))
        } else {
            // KotlinPoet's FunSpec always emits `: Unit` for expression bodies when no return type is set.
            omittedReturnType
        }
        val instances = sealedInstances.map { CodeBlock.of("%T", it.toClassName()) }
        if (annotation.collectionLiteral && !annotation.returnType && annotation.rawType != RawType.List) {
            environment.logger.error(
                message = "Cannot omit [returnType] when [collectionLiteral] is enabled for [${annotation.rawType}] (collection literals without an expected type default to List).",
                symbol = sealed,
            )
        }
        val collectionBuilder = if (annotation.collectionLiteral) {
            CodeBlock.of("[%L]", instances.joinToCode())
        } else {
            CodeBlock.of(
                "%M(%L)",
                annotation.rawType.builderMemberName(),
                instances.joinToCode(),
            )
        }
        val kdoc = CodeBlock.of(
            "@return [%T] of sealed object instances of type [%T].",
            rawClassName,
            sealedClassName,
        )

        val companionVisibility = companion?.let { maxOf(visibility, it.getVisibility(annotation)) } ?: visibility
        if (annotation.companionExtension) {
            // Companion extension (experimental syntax, requires -Xcompanion-blocks-and-extensions)
            return listOf(
                FunSpec.builder(methodName)
                    .addKdoc(kdoc)
                    .addModifiers(companionVisibility.toKModifier(), KModifier.COMPANION)
                    .receiver(sealedClassName)
                    .returns(returnType)
                    .addCode("return %L", collectionBuilder)
                    .build(),
            )
        }

        val kClassReceiver = KClass::class.asClassName().parameterizedBy(sealed.receiverTypeName(sealedClassName))
        // Extension on the KClass
        val kClassFun = FunSpec.builder(methodName)
            .addKdoc(kdoc)
            .addModifiers(visibility.toKModifier())
            .receiver(kClassReceiver)
            .returns(returnType)
            .addCode("return %L", collectionBuilder)
            .build()

        if (companion == null) return listOf(kClassFun)

        // Extension on the companion object
        val companionFun = FunSpec.builder(methodName)
            .addKdoc(kdoc)
            .addModifiers(companionVisibility.toKModifier())
            .receiver(companion.toClassName())
            .returns(returnType)
            .addCode("return %T::class.%N()", sealedClassName, methodName)
            .build()

        return listOf(kClassFun, companionFun)
    }

    /**
     * @return the companion object of [this] declaration or `null` if it does not exist.
     */
    private fun KSClassDeclaration.companionOrNull() = declarations
        .filterIsInstance<KSClassDeclaration>()
        .singleOrNull { it.isCompanionObject }

    private fun KSClassDeclaration.getVisibility(
        annotation: SealedObjectInstances,
    ): Visibility = when (val visibility = annotation.visibility) {
        Public, Internal, Private -> visibility

        Unspecified -> when (getVisibility()) {
            PUBLIC -> Public
            PROTECTED, INTERNAL, LOCAL, JAVA_PACKAGE -> Internal
            PRIVATE -> Private
        }
    }.also { if (it == Private) environment.logger.error("Unsupported [private] visibility.", this) }

    private fun Visibility.toKModifier() = when (this) {
        Unspecified, Public -> KModifier.PUBLIC
        Internal -> KModifier.INTERNAL
        Private -> KModifier.PRIVATE
    }

    private fun RawType.className() = when (this) {
        RawType.Array -> Array::class.asClassName()
        RawType.List -> List::class.asClassName()
        RawType.Set -> Set::class.asClassName()
    }

    private fun RawType.builderMemberName() = when (this) {
        RawType.Array -> MemberName("kotlin", "arrayOf")
        RawType.List -> MemberName("kotlin.collections", "listOf")
        RawType.Set -> MemberName("kotlin.collections", "setOf")
    }

    private fun KSClassDeclaration.receiverTypeName(className: ClassName): TypeName =
        typeParameters.takeUnless { it.isEmpty() }
            ?.let { className.parameterizedBy(List(it.size) { STAR }) }
            ?: className

    private fun KSClassDeclaration.returnTypeName(className: ClassName): TypeName {
        if (typeParameters.isEmpty()) return className
        val typeParamResolver = typeParameters.toTypeParameterResolver()
        val typeParamNames = typeParameters.mapTo(mutableSetOf()) { it.name.asString() }
        val projectedArgs = typeParameters.map { typeParam ->
            val bounds = typeParam.bounds.toList()
            val boundType = when (bounds.size) {
                0 -> null
                1 -> bounds.single().toTypeName(typeParamResolver).eraseTypeParameters(typeParamNames)
                else -> null
            }
            if (boundType == null || boundType == STAR || boundType.copy(annotations = emptyList()) == ANY.copy(nullable = true)) {
                STAR
            } else {
                when (typeParam.variance) {
                    INVARIANT -> WildcardTypeName.producerOf(boundType)
                    COVARIANT -> boundType
                    CONTRAVARIANT, KspStar -> STAR
                }
            }
        }
        return className.parameterizedBy(projectedArgs)
    }

    /**
     * Replaces references to class-level type parameters (which are not in scope on the generated
     * top-level extension function) so that the resulting bound is always denotable and satisfies
     * Kotlin's upper-bound checks.
     */
    private fun TypeName.eraseTypeParameters(typeParamNames: Set<String>): TypeName = when (this) {
        is TypeVariableName -> if (name in typeParamNames) STAR else this

        // Direct type-variable arguments (e.g. `Comparable<T>`, `MutableList<A>`) can safely become
        // `*`. If a class-level type parameter appears nested inside another type argument (e.g.
        // `MutableList<List<A>>`), neither `MutableList<*>` nor `MutableList<List<*>>` is guaranteed
        // to be both a subtype of the substituted bound and a supertype of all instances, so the
        // entire parameter must be star-projected.
        is ParameterizedTypeName -> if (typeArguments.any { it !is TypeVariableName && it.containsTypeParameter(typeParamNames) }) {
            STAR
        } else {
            copy(
                typeArguments = typeArguments.map { arg ->
                    if (arg.containsTypeParameter(typeParamNames)) STAR else arg
                },
            )
        }

        is LambdaTypeName -> if (containsTypeParameter(typeParamNames)) STAR else this

        is WildcardTypeName -> if (containsTypeParameter(typeParamNames)) STAR else this

        else -> this
    }

    @OptIn(ExperimentalKotlinPoetApi::class)
    private fun TypeName.containsTypeParameter(typeParamNames: Set<String>): Boolean = when (this) {
        is TypeVariableName -> name in typeParamNames

        is ParameterizedTypeName -> typeArguments.any { it.containsTypeParameter(typeParamNames) }

        is LambdaTypeName -> receiver?.containsTypeParameter(typeParamNames) == true ||
            parameters.any { it.type.containsTypeParameter(typeParamNames) } ||
            returnType.containsTypeParameter(typeParamNames) ||
            contextParameters.any { it.containsTypeParameter(typeParamNames) }

        is WildcardTypeName -> inTypes.any { it.containsTypeParameter(typeParamNames) } ||
            outTypes.any { it.containsTypeParameter(typeParamNames) }

        else -> false
    }

    private companion object {
        const val OMITTED_RETURN_TYPE_NAME = "__SOI_OMITTED_RETURN_TYPE__"
    }
}
