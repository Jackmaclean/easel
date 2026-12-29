package io.github.xororz.localdream.data

import android.content.Context
import io.github.xororz.localdream.service.EaselStoryEngine
import io.github.xororz.localdream.service.EaselTools
import java.io.File

/** What Easel keeps on the phone, by group, with sizes. Used by the Storage screen. */
object EaselStorage {
    /** whole = delete the folder itself (a model, a story AI); otherwise a shared folder is only emptied. */
    data class Item(val label: String, val bytes: Long, val files: List<File>, val note: String = "", val modelId: String? = null, val whole: Boolean = false)
    data class Group(val title: String, val hint: String, val items: List<Item>) {
        val bytes get() = items.sumOf { it.bytes }
    }

    fun size(f: File): Long = if (!f.exists()) 0 else if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun scan(c: Context): List<Group> {
        val models = Model.getModelsDir(c)
        val modelItems = models.listFiles().orEmpty().filter { it.isDirectory && it.name != "controlnet" }
            .map { d ->
                val kind = when {
                    File(d, "SDXL").exists() -> "SDXL"
                    File(d, "inpaint").exists() -> "SD 1.5 inpainting"
                    File(d, "unet.mnn").exists() || File(d, "finished").exists() -> "SD 1.5"
                    else -> "other"
                }
                Item(d.name, size(d), listOf(d), kind, modelId = d.name, whole = true)
            }.sortedByDescending { it.bytes }
        val controls = File(models, "controlnet").listFiles().orEmpty().filter { it.isDirectory }
            .map { Item(it.name, size(it), listOf(it), "SD 1.5 ControlNet", whole = true) }.sortedByDescending { it.bytes }
        val loras = LoraLibrary.dir(c).listFiles().orEmpty().filter { it.isFile }
            .map { Item(it.nameWithoutExtension, it.length(), listOf(it), if (runCatching { LoraLibrary.isSdxl(c, it) }.getOrDefault(false)) "SDXL LoRA" else "SD 1.5 LoRA") }.sortedByDescending { it.bytes }
        val llms = listOf(
            Triple("Story AI: Fast (1.5B)", EaselLlm.dir(c), "Easel's helper and the fast story AI"),
            Triple("Story AI: Smart (3B, unrestricted)", EaselLlm.dir3(c), ""),
            Triple("Story AI: Big (7B, unrestricted)", EaselLlm.dir7(c), ""),
            Triple("OLD Story AI: Smart (3B, standard) - no longer used, safe to delete", EaselLlm.legacyDir3(c), "Replaced in 1.55"),
            Triple("OLD Story AI: Big (7B, standard) - no longer used, safe to delete", EaselLlm.legacyDir7(c), "Replaced in 1.55"),
        ).filter { it.second.exists() && size(it.second) > 0 }.map { Item(it.first, size(it.second), listOf(it.second), it.third, whole = true) }
        val emb = ModelStorage.embeddingsDir(c).listFiles().orEmpty().filter { it.isFile }.map { Item(it.nameWithoutExtension, it.length(), listOf(it), "SD 1.5 embedding") }
        val pictures = listOf(
            Item("Easel Stories pictures", size(EaselStoryEngine.picsDir(c)), listOf(EaselStoryEngine.picsDir(c)), "Story pictures disappear from your stories"),
            Item("Create history", size(File(c.filesDir, "history")), listOf(File(c.filesDir, "history")), "Your Gallery history in Easel"),
        ).filter { it.bytes > 0 }
        val root = ModelStorage.root(c)
        val leftovers = listOf(
            Item("LoRA working copy and saved LoRA sets", size(File(root, "lora_work")), listOf(File(root, "lora_work")), "Made again when needed; the last 2 LoRA sets are kept so they apply in seconds"),
            Item("Unfinished downloads", size(ModelStorage.tempDownloadsDir(c)), listOf(ModelStorage.tempDownloadsDir(c))),
            Item("Claude results cache", size(EaselTools.cacheDir(c)), listOf(EaselTools.cacheDir(c)), "Last results Claude can still edit"),
            Item("Temporary files", size(c.cacheDir) - size(EaselTools.cacheDir(c)), c.cacheDir.listFiles().orEmpty().filter { it.name != "easel_results" }),
            Model.getModelsDir(c).listFiles().orEmpty().filter { it.name.endsWith(".sdxlimport") || it.name.endsWith(".part") }.let { dead ->
                Item("Unfinished model imports", dead.sumOf { size(it) }, dead, "Stopped imports; start the import again", whole = true)
            },
            Item("Mixed model files", (c.getExternalFilesDir(null)?.listFiles().orEmpty().filter { it.name.endsWith(".safetensors") }).sumOf { it.length() },
                c.getExternalFilesDir(null)?.listFiles().orEmpty().filter { it.name.endsWith(".safetensors") }, "Already imported as models"),
        ).filter { it.bytes > 0 }
        return listOf(
            Group("Picture models", "Each one is Easel's converted copy. The file you downloaded is not needed any more.", modelItems),
            Group("Story AIs", "The AIs that write stories and help with prompts.", llms),
            Group("LoRAs", "", loras),
            Group("ControlNets", "Guides for drawing from sketches and outlines.", controls),
            Group("Embeddings", "", emb),
            Group("Pictures", "Pictures saved to your Gallery are not in here.", pictures),
            // 2.36: the part that was counted nowhere before, so the total here is the same as in Android's app info
            Group("Easel itself", "Stories, the Gallery list, styles and settings. To clear parts of it, use Manage.",
                listOf(Item("Stories, settings and lists", listOf("app_webview", "databases", "shared_prefs", "code_cache", "no_backup").sumOf { size(File(c.dataDir, it)) }, emptyList(), "Not deleted here")).filter { it.bytes > 0 }),
            Group("Leftovers", "Safe to clean: Easel makes these again when it needs them.", leftovers),
        ).filter { it.items.isNotEmpty() }
    }

    /** Total app data, so the screen can show what is not in a group. */
    fun appTotal(c: Context): Long {
        val roots = mutableSetOf(c.dataDir, ModelStorage.root(c))
        c.getExternalFilesDir(null)?.let { roots.add(it) }
        // filesDir may contain the models root (internal storage): count each file once
        return roots.flatMap { r -> r.walkTopDown().filter { it.isFile }.map { it.canonicalPath to it.length() }.toList() }
            .distinctBy { it.first }.sumOf { it.second }
    }

    fun delete(item: Item): Long {
        val b = item.bytes
        for (f in item.files) when {
            f.isFile -> f.delete()
            item.whole -> f.deleteRecursively()
            else -> f.listFiles()?.forEach { it.deleteRecursively() }
        }
        return b
    }

    fun cleanLeftovers(c: Context): Long =
        scan(c).firstOrNull { it.title == "Leftovers" }?.items?.filter { !it.label.startsWith("Claude") }?.sumOf { delete(it) } ?: 0L

    fun mb(b: Long): String = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else "${b / 1_000_000} MB"
}
