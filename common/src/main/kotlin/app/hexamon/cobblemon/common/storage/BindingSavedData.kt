package app.hexamon.cobblemon.common.storage

import app.hexamon.cobblemon.core.domain.NpcBinding
import app.hexamon.cobblemon.core.domain.PolicyMode
import app.hexamon.cobblemon.core.domain.SearchMode
import net.minecraft.core.HolderLookup
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.util.datafix.DataFixTypes
import net.minecraft.world.level.saveddata.SavedData
import java.util.UUID

/**
 * All dimensions use the Overworld's `hexamon_cobblemon_bindings` file. A trainer that changes dimensions
 * keeps its binding as long as its UUID stays the same.
 */
class BindingSavedData :
    SavedData(),
    BindingRepository {
    private val npcBindings: MutableMap<UUID, NpcBinding> = LinkedHashMap()
    private val classBindings: MutableMap<ResourceLocation, NpcBinding> = LinkedHashMap()

    override fun getNpcBinding(npcUuid: UUID): NpcBinding? = npcBindings[npcUuid]

    override fun putNpcBinding(
        npcUuid: UUID,
        binding: NpcBinding
    ) {
        npcBindings[npcUuid] = binding
        setDirty()
    }

    override fun removeNpcBinding(npcUuid: UUID): Boolean {
        val removed = npcBindings.remove(npcUuid) != null
        if (removed) setDirty()
        return removed
    }

    override fun allNpcBindings(): Map<UUID, NpcBinding> = LinkedHashMap(npcBindings)

    override fun getClassBinding(npcClassId: ResourceLocation): NpcBinding? = classBindings[npcClassId]

    override fun putClassBinding(
        npcClassId: ResourceLocation,
        binding: NpcBinding
    ) {
        classBindings[npcClassId] = binding
        setDirty()
    }

    override fun removeClassBinding(npcClassId: ResourceLocation): Boolean {
        val removed = classBindings.remove(npcClassId) != null
        if (removed) setDirty()
        return removed
    }

    override fun allClassBindings(): Map<ResourceLocation, NpcBinding> = LinkedHashMap(classBindings)

    override fun save(
        tag: CompoundTag,
        registries: HolderLookup.Provider
    ): CompoundTag {
        tag.putInt(KEY_SCHEMA_VERSION, SCHEMA_VERSION)

        val npcList = ListTag()
        for ((uuid, binding) in npcBindings) {
            val entry = encodeBinding(binding)
            entry.putUUID(KEY_NPC_UUID, uuid)
            npcList.add(entry)
        }
        tag.put(KEY_NPC_BINDINGS, npcList)

        val classList = ListTag()
        for ((classId, binding) in classBindings) {
            val entry = encodeBinding(binding)
            entry.putString(KEY_NPC_CLASS, classId.toString())
            classList.add(entry)
        }
        tag.put(KEY_CLASS_BINDINGS, classList)
        return tag
    }

    companion object {
        const val STORAGE_NAME: String = "hexamon_cobblemon_bindings"
        const val SCHEMA_VERSION: Int = 1

        private const val KEY_SCHEMA_VERSION = "schema_version"
        private const val KEY_NPC_BINDINGS = "npc_bindings"
        private const val KEY_CLASS_BINDINGS = "class_bindings"
        private const val KEY_NPC_UUID = "npc_uuid"
        private const val KEY_NPC_CLASS = "npc_class"
        private const val KEY_MODEL_ID = "model_id"
        private const val KEY_FORMAT_ID = "format_id"
        private const val KEY_SEARCH_MODE = "search_mode"
        private const val KEY_POLICY_KIND = "policy_kind"
        private const val KEY_POLICY_TEMP = "policy_temperature"
        private const val KEY_TARGET_ELO = "target_elo"
        private const val KEY_BOUND_AT = "bound_at"
        private const val KEY_BOUND_BY = "bound_by"
        private const val KEY_NPC_LABEL = "npc_label"

        val FACTORY: Factory<BindingSavedData> =
            Factory(
                { BindingSavedData() },
                { tag, registries -> load(tag, registries) },
                DataFixTypes.SAVED_DATA_RANDOM_SEQUENCES
            )

        fun forServerOrNull(server: MinecraftServer): BindingSavedData? {
            val overworld = server.overworld() ?: return null
            return overworld.dataStorage.computeIfAbsent(FACTORY, STORAGE_NAME)
        }

        fun load(
            tag: CompoundTag,
            @Suppress("UNUSED_PARAMETER") registries: HolderLookup.Provider
        ): BindingSavedData {
            val data = BindingSavedData()
            val npcList = tag.getList(KEY_NPC_BINDINGS, Tag.TAG_COMPOUND.toInt())
            for (i in 0 until npcList.size) {
                val entry = npcList.getCompound(i)
                if (!entry.hasUUID(KEY_NPC_UUID)) continue
                val uuid = entry.getUUID(KEY_NPC_UUID)
                data.npcBindings[uuid] = decodeBinding(entry)
            }

            val classList = tag.getList(KEY_CLASS_BINDINGS, Tag.TAG_COMPOUND.toInt())
            for (i in 0 until classList.size) {
                val entry = classList.getCompound(i)
                val rawId = entry.getString(KEY_NPC_CLASS)
                val id = ResourceLocation.tryParse(rawId) ?: continue
                data.classBindings[id] = decodeBinding(entry)
            }
            return data
        }

        // Leave inherited settings out of the save. Writing today's default would pin that value in the world.
        internal fun encodeBinding(binding: NpcBinding): CompoundTag {
            val tag = CompoundTag()
            binding.modelId?.let { tag.putString(KEY_MODEL_ID, it) }
            binding.formatId?.let { tag.putString(KEY_FORMAT_ID, it) }
            binding.searchMode?.let { tag.putString(KEY_SEARCH_MODE, it.key) }
            binding.policyMode?.let { policy ->
                when (policy) {
                    PolicyMode.Default -> tag.putString(KEY_POLICY_KIND, "default")
                    PolicyMode.Greedy -> tag.putString(KEY_POLICY_KIND, "greedy")
                    is PolicyMode.Sampled -> {
                        tag.putString(KEY_POLICY_KIND, "sampled")
                        tag.putDouble(KEY_POLICY_TEMP, policy.temperature)
                    }
                }
            }
            binding.targetElo?.let { tag.putInt(KEY_TARGET_ELO, it) }
            tag.putLong(KEY_BOUND_AT, binding.boundAtEpochMillis)
            tag.putString(KEY_BOUND_BY, binding.boundByName)
            tag.putString(KEY_NPC_LABEL, binding.lastKnownNpcLabel)
            return tag
        }

        internal fun decodeBinding(tag: CompoundTag): NpcBinding {
            val modelId = if (tag.contains(KEY_MODEL_ID)) tag.getString(KEY_MODEL_ID).ifBlank { null } else null
            val formatId = if (tag.contains(KEY_FORMAT_ID)) tag.getString(KEY_FORMAT_ID).ifBlank { null } else null
            val searchMode =
                if (tag.contains(KEY_SEARCH_MODE)) {
                    SearchMode.fromWireOrKey(tag.getString(KEY_SEARCH_MODE))
                } else {
                    null
                }
            val policyMode =
                if (tag.contains(KEY_POLICY_KIND)) {
                    when (tag.getString(KEY_POLICY_KIND)) {
                        "greedy" -> PolicyMode.Greedy
                        "sampled" -> {
                            val temp = tag.getDouble(KEY_POLICY_TEMP)
                            if (temp > 0.0 && temp <= PolicyMode.MAX_TEMPERATURE) {
                                PolicyMode.Sampled(temp)
                            } else {
                                PolicyMode.Default
                            }
                        }
                        else -> PolicyMode.Default
                    }
                } else {
                    null
                }
            val targetElo =
                if (tag.contains(KEY_TARGET_ELO)) {
                    val raw = tag.getInt(KEY_TARGET_ELO)
                    if (raw == 0 || raw in NpcBinding.MIN_TARGET_ELO..NpcBinding.MAX_TARGET_ELO) raw else null
                } else {
                    null
                }
            return NpcBinding(
                modelId = modelId,
                formatId = formatId,
                searchMode = searchMode,
                policyMode = policyMode,
                targetElo = targetElo,
                boundAtEpochMillis = tag.getLong(KEY_BOUND_AT),
                boundByName = tag.getString(KEY_BOUND_BY),
                lastKnownNpcLabel = tag.getString(KEY_NPC_LABEL)
            )
        }
    }
}
