package com.apkzero.engine.modifier

import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

data class ManifestPatchResult(
    val patchedBytes: ByteArray,
    val removedComponents: Int,
    val removedPermissions: Int
)

class ManifestAdModifier {

    fun patchManifest(
        manifestBytes: ByteArray,
        componentsToRemove: Set<String>,
        permissionsToRemove: Set<String>,
        metaDataToRemove: Set<String>
    ): ManifestPatchResult {
        val manifest = AndroidManifestBlock()
        manifest.readBytes(ByteArrayInputStream(manifestBytes))

        var removedComponents = 0
        var removedPermissions = 0

        val root = manifest.manifestElement
        if (root != null) {
            val perms = root.getElements("uses-permission").asSequence().toList()
            for (perm in perms) {
                val name = perm.searchAttributeByName("name")?.valueAsString ?: continue
                if (name in permissionsToRemove) {
                    root.remove(perm)
                    removedPermissions++
                }
            }

            val app = root.getElement("application")
            if (app != null) {
                val componentTags = listOf("activity", "activity-alias", "service", "receiver", "provider")
                for (tag in componentTags) {
                    val elements = app.getElements(tag).asSequence().toList()
                    for (el in elements) {
                        val name = el.searchAttributeByName("name")?.valueAsString ?: continue
                        if (name in componentsToRemove) {
                            app.remove(el)
                            removedComponents++
                        }
                    }
                }
                val metas = app.getElements("meta-data").asSequence().toList()
                for (meta in metas) {
                    val name = meta.searchAttributeByName("name")?.valueAsString ?: continue
                    if (name in metaDataToRemove) {
                        app.remove(meta)
                        removedComponents++
                    }
                }
            }
        }

        manifest.refresh()
        val out = ByteArrayOutputStream()
        manifest.writeBytes(out)
        return ManifestPatchResult(
            patchedBytes = out.toByteArray(),
            removedComponents = removedComponents,
            removedPermissions = removedPermissions
        )
    }
}
