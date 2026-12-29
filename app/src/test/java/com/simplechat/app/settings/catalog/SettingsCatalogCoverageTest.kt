package com.simplechat.app.settings.catalog

import com.simplechat.app.data.ProviderProfile
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.offline.OfflineAsrPrefs
import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardSettings
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.net.NetworkPreferences
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.zine.ZineSettings
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置目录单一事实源（Single Source of Truth）全量覆盖门禁单测（纯 JVM，零 Android 依赖）。
 *
 * 强制约束：
 * 1. 核心 9 个持久化配置数据类的**每一个实例字段**必须登记在 `fieldBindings` 或显式豁免于
 *    `excludedInternalFields`，防止后续新增设置项时遗忘同步给设置助手；
 * 2. 所有 L3 高危项必须严格为 `ActionOnly` 且不可写；L0 诊断项必须严格为 `ReadOnly` 且不可写；
 * 3. 紧凑目录索引与 JSON Schema 序列化健全、路由与分类枚举双向可逆。
 */
class SettingsCatalogCoverageTest {

    private val trackedConfigClasses: List<Class<*>> = listOf(
        StoredSettings::class.java,
        ProviderProfile::class.java,
        MediaConfig::class.java,
        MemoryState::class.java,
        NetworkPreferences::class.java,
        MedicationState::class.java,
        RewardSettings::class.java,
        ZineSettings::class.java,
        OfflineAsrPrefs::class.java,
    )

    private fun declaredInstanceFields(clazz: Class<*>): Set<String> =
        clazz.declaredFields
            .filter { field ->
                !Modifier.isStatic(field.modifiers) &&
                    !field.isSynthetic &&
                    '$' !in field.name
            }
            .mapTo(LinkedHashSet()) { "${clazz.simpleName}.${it.name}" }

    @Test
    fun privateCatalogHidesReminderAndRelatedZineSettingOnly() {
        val visible = SettingsCatalogRegistry.all.filterNot { it.concernsMedication }.map { it.key }
        assertTrue(Keys.MEDICATION_REMINDER_TIME !in visible)
        assertTrue(Keys.ZINE_WAIT_FOR_MEDICATION !in visible)
        assertTrue(Keys.ZINE_AUTO_BIND in visible)
    }

    @Test
    fun birthdaySearchLeadsToManualSettingsOnly() {
        for (term in listOf("生日", "生日开屏", "birthday")) {
            val hit = SettingsCatalogRegistry.all.maxBy { SettingsCatalogLogic.scoreDescriptor(it, term) }
            assertEquals(AppSettingRoute.BIRTHDAY, hit.route)
            assertEquals(SettingValueSpec.ActionOnly, hit.valueSpec)
            assertFalse(hit.isWritable)
        }
    }

    @Test
    fun personalDescriptionCanBeLocatedButOnlyEditedByTheUser() {
        val hit = SettingsCatalogRegistry.all.maxBy { SettingsCatalogLogic.scoreDescriptor(it, "个人描述") }
        assertEquals(Keys.APPEARANCE_USER_DESCRIPTION, hit.key)
        assertEquals(AppSettingRoute.SETTINGS_ROOT, hit.route)
        assertEquals(SettingValueSpec.ActionOnly, hit.valueSpec)
        assertFalse(hit.isWritable)
    }

    @Test
    fun allDescriptorsHaveUniqueNonBlankKeysAndCoverAllCategories() {
        val all = SettingsCatalogRegistry.all
        assertTrue("设置目录应覆盖公开版主要设置项", all.size >= 80)

        val seenKeys = LinkedHashSet<String>()
        val duplicates = mutableListOf<String>()
        for (desc in all) {
            assertTrue("key 不能为空", desc.key.isNotBlank())
            assertTrue("titleZh 不能为空: ${desc.key}", desc.titleZh.isNotBlank())
            assertTrue("titleEn 不能为空: ${desc.key}", desc.titleEn.isNotBlank())
            assertTrue("summaryZh 不能为空: ${desc.key}", desc.summaryZh.isNotBlank())
            assertTrue("summaryEn 不能为空: ${desc.key}", desc.summaryEn.isNotBlank())
            assertTrue("keywords 不能为空: ${desc.key}", desc.keywords.isNotEmpty())
            assertEquals("descriptor(key) 应精确命中: ${desc.key}", desc, SettingsCatalogRegistry.descriptor(desc.key))
            if (!seenKeys.add(desc.key)) {
                duplicates += desc.key
            }
        }
        assertTrue("存在重复设置 key: $duplicates", duplicates.isEmpty())

        for (category in SettingCategory.entries) {
            val items = SettingsCatalogRegistry.byCategory(category)
            assertTrue("分类 ${category.id} 不能为空", items.isNotEmpty())
        }
    }

    @Test
    fun everyPersistentConfigFieldIsRegisteredOrExplicitlyExcluded() {
        val actualFields = linkedSetOf<String>()
        for (clazz in trackedConfigClasses) {
            val fields = declaredInstanceFields(clazz)
            assertTrue("${clazz.simpleName} 应包含实例字段", fields.isNotEmpty())
            actualFields += fields
        }

        val bound = SettingsCatalogRegistry.fieldBindings
        val excluded = SettingsCatalogRegistry.excludedInternalFields

        val overlap = bound.keys intersect excluded.keys
        assertTrue("字段不能同时出现在 fieldBindings 和 excludedInternalFields: $overlap", overlap.isEmpty())

        val missing = actualFields - bound.keys - excluded.keys
        assertTrue(
            "发现未在 SettingsCatalogRegistry 登记或显式豁免的配置字段（新增设置请同步更新目录与测试）：$missing",
            missing.isEmpty(),
        )

        val stale = (bound.keys + excluded.keys) - actualFields
        assertTrue(
            "SettingsCatalogRegistry 中存在已删除或拼写错误的过期字段映射：$stale",
            stale.isEmpty(),
        )

        val danglingKeys = bound.entries.filter { (_, catalogKey) ->
            SettingsCatalogRegistry.descriptor(catalogKey) == null
        }
        assertTrue("fieldBindings 指向了不存在的目录 key：$danglingKeys", danglingKeys.isEmpty())
    }

    @Test
    fun riskLevelsStrictlyMatchValueSpecsAndWritability() {
        for (desc in SettingsCatalogRegistry.all) {
            when (desc.riskLevel) {
                SettingRiskLevel.L3_FORBIDDEN -> {
                    assertEquals(
                        "L3 项 ${desc.key} 必须为 ActionOnly",
                        SettingValueSpec.ActionOnly,
                        desc.valueSpec,
                    )
                    assertFalse("L3 项 ${desc.key} 绝不允许 isWritable=true", desc.isWritable)
                }
                SettingRiskLevel.L0_DIAGNOSTIC -> {
                    assertEquals(
                        "L0 诊断项 ${desc.key} 必须为 ReadOnly",
                        SettingValueSpec.ReadOnly,
                        desc.valueSpec,
                    )
                    assertFalse("L0 诊断项 ${desc.key} 不允许 isWritable=true", desc.isWritable)
                }
                SettingRiskLevel.L1_SAFE, SettingRiskLevel.L2_IMPACT -> {
                    assertTrue("可写项 ${desc.key} 应返回 isWritable=true", desc.isWritable)
                    assertFalse(
                        "可写项 ${desc.key} 不能使用 ReadOnly 规格",
                        desc.valueSpec is SettingValueSpec.ReadOnly,
                    )
                    assertFalse(
                        "可写项 ${desc.key} 不能使用 ActionOnly 规格",
                        desc.valueSpec is SettingValueSpec.ActionOnly,
                    )
                }
            }
        }
        assertEquals(
            SettingsCatalogRegistry.all.count { it.isWritable },
            SettingsCatalogRegistry.writableDescriptors().size,
        )
    }

    @Test
    fun securityRedlineSettingsAreHardcodedAsL3Forbidden() {
        for (field in listOf("searchApiKey", "searchApiKeys", "otherSearchApiKeys")) {
            assertEquals(Keys.MEDIA_CREDENTIALS_AND_URLS, SettingsCatalogRegistry.fieldBindings["MediaConfig.$field"])
        }
        assertEquals(Keys.ZINE_COVER_MODEL, SettingsCatalogRegistry.fieldBindings["MediaConfig.monetwlCover"])
        val redlineKeys = listOf(
            Keys.API_API_KEYS,
            Keys.API_BASE_URL,
            Keys.API_PROFILE_LIFECYCLE,
            Keys.API_MODEL_CURATION,
            Keys.MEDIA_CREDENTIALS_AND_URLS,
            Keys.MEDIA_IMPORT_CONFIG_JSON,
            Keys.VOICE_OFFLINE_ASR_DOWNLOAD,
            Keys.MCP_SERVER_CREDENTIALS_AND_URL,
            Keys.MEMORY_CLEAR_ALL,
            Keys.APPEARANCE_ASSISTANT_AVATAR,
            Keys.REWARD_VISUAL_REFS_AND_PLACE,
            Keys.ZINE_COVER_MODEL,
            Keys.ZINE_CUSTOM_PAW_AND_DELETE,
            Keys.BALANCE_MONETWL_TOKEN,
            Keys.SYSTEM_PERMISSIONS,
            Keys.DATA_BACKUP_EXPORT_IMPORT,
            Keys.DATA_DELETE_ALL,
        )
        for (key in redlineKeys) {
            val desc = SettingsCatalogRegistry.descriptor(key)
            assertNotNull("高危红线项 $key 必须存在于目录中", desc)
            assertEquals("高危红线项 $key 必须标记为 L3_FORBIDDEN", SettingRiskLevel.L3_FORBIDDEN, desc!!.riskLevel)
            assertEquals("高危红线项 $key 必须为 ActionOnly", SettingValueSpec.ActionOnly, desc.valueSpec)
            assertFalse("高危红线项 $key 不可写", desc.isWritable)
        }
    }

    @Test
    fun compactCategoryIndexAndDescriptorJsonSchemaAreValidAndCompact() {
        val index = SettingsCatalogRegistry.compactCategoryIndexText()
        assertTrue("紧凑目录索引不能为空", index.isNotBlank())
        assertTrue(
            "紧凑目录索引应保持轻量以支持渐进披露（当前 ${index.length} 字符）",
            index.length < 6_000,
        )
        for (category in SettingCategory.entries) {
            assertTrue("紧凑索引缺少分类 ${category.id}", index.contains(category.id))
        }
        for (desc in SettingsCatalogRegistry.all) {
            assertTrue("紧凑索引缺少设置项 ${desc.key}", index.contains(desc.key))
            val json = SettingsCatalogRegistry.descriptorDetailJson(desc)
            assertTrue("详情 JSON 缺少 key: ${desc.key}", "key" in json)
            assertTrue("详情 JSON 缺少 risk_level: ${desc.key}", "risk_level" in json)
            assertTrue("详情 JSON 缺少 route: ${desc.key}", "route" in json)
            assertTrue("详情 JSON 缺少 value_spec: ${desc.key}", "value_spec" in json)
        }
    }

    @Test
    fun routesAndCategoriesRoundTripCleanly() {
        for (route in AppSettingRoute.entries) {
            assertEquals(route, AppSettingRoute.fromWireName(route.wireName))
            assertEquals(route, AppSettingRoute.fromWireName(route.name))
            assertEquals(route, AppSettingRoute.fromWireName("  ${route.wireName.uppercase()}  "))
        }
        assertEquals(null, AppSettingRoute.fromWireName("nonexistent_route"))
        assertEquals(null, AppSettingRoute.fromWireName(""))

        for (category in SettingCategory.entries) {
            assertEquals(category, SettingCategory.fromId(category.id))
            assertEquals(category, SettingCategory.fromId(category.name))
        }
        assertEquals(null, SettingCategory.fromId("unknown_cat"))
    }
}
