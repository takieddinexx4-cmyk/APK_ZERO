package com.apkzero.engine.modifier

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11n
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.rewriter.DexRewriter
import com.android.tools.smali.dexlib2.rewriter.MethodRewriter
import com.android.tools.smali.dexlib2.rewriter.Rewriter
import com.android.tools.smali.dexlib2.rewriter.RewriterModule
import com.android.tools.smali.dexlib2.rewriter.Rewriters
import com.android.tools.smali.dexlib2.writer.io.FileDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream

data class DexStubResult(
    val outputFile: File,
    val methodsStubbed: Int
)

class DexAdStubber {

    /**
     * Stubs ad SDK initialization / load methods in a single DEX file with heap headroom guard.
     * Only invoked in Advanced Mode after explicit user confirmation.
     */
    fun stubDexFile(
        inputDex: File,
        outputDex: File,
        targetClassPrefixes: Set<String>,
        targetSdk: Int = 35
    ): DexStubResult {
        ensureHeapHeadroom(minFreeBytes = 48L * 1024L * 1024L)
        val opcodes = Opcodes.forApi(targetSdk.coerceIn(26, 35))
        var stubCount = 0

        val dexFile = FileInputStream(inputDex).use { fis ->
            DexBackedDexFile.fromInputStream(opcodes, BufferedInputStream(fis, 64 * 1024))
        }

        val rewriter = DexRewriter(object : RewriterModule() {
            override fun getMethodRewriter(rewriters: Rewriters): Rewriter<Method> {
                return object : MethodRewriter(rewriters) {
                    override fun rewrite(value: Method): Method {
                        val dotClass = value.definingClass.removePrefix("L").removeSuffix(";").replace('/', '.')
                        val isTargetClass = targetClassPrefixes.any { dotClass.startsWith(it) }
                        val isStubbableName = value.name in STUBBABLE_METHOD_NAMES
                        if (isTargetClass && isStubbableName && value.implementation != null && canSafelyStubReturnType(value.returnType)) {
                            stubCount++
                            return object : RewrittenMethod(value) {
                                override fun getImplementation(): MethodImplementation {
                                    return createStubImplementation(value.returnType)
                                }
                            }
                        }
                        return super.rewrite(value)
                    }
                }
            }
        })

        val rewrittenDex = rewriter.dexFileRewriter.rewrite(dexFile)
        val dexPool = DexPool(opcodes)
        for (classDef in rewrittenDex.classes) {
            dexPool.internClass(classDef)
        }
        dexPool.writeTo(FileDataStore(outputDex))

        return DexStubResult(outputFile = outputDex, methodsStubbed = stubCount)
    }

    private fun canSafelyStubReturnType(returnType: String): Boolean {
        return returnType == "V" || returnType == "Z" || returnType == "I"
    }

    private fun createStubImplementation(returnType: String): MethodImplementation {
        val impl = MutableMethodImplementation(1)
        when (returnType) {
            "V" -> impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
            "Z", "I" -> {
                impl.addInstruction(BuilderInstruction11n(Opcode.CONST_4, 0, 0))
                impl.addInstruction(BuilderInstruction11x(Opcode.RETURN, 0))
            }
            else -> impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
        }
        return impl
    }

    private fun ensureHeapHeadroom(minFreeBytes: Long) {
        val runtime = Runtime.getRuntime()
        val used = runtime.totalMemory() - runtime.freeMemory()
        val available = runtime.maxMemory() - used
        if (available < minFreeBytes) {
            System.gc()
            val afterUsed = runtime.totalMemory() - runtime.freeMemory()
            val afterAvail = runtime.maxMemory() - afterUsed
            if (afterAvail < minFreeBytes) {
                throw OutOfMemoryError(
                    "Insufficient JVM heap headroom (${afterAvail / (1024 * 1024)} MB) for safe DEX rewriting."
                )
            }
        }
    }

    companion object {
        private val STUBBABLE_METHOD_NAMES = setOf(
            "initialize", "init", "initializeSdk", "loadAd", "loadAds", "show", "showAd", "requestAd"
        )
    }
}
