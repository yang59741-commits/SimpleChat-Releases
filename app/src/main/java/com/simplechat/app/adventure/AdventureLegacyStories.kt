package com.simplechat.app.adventure

/** 仅用于恢复旧局和备份。保留消息署名和路线图所需的名字，续读以会话正文为准。 */
internal object AdventureLegacyStories {
    val stories = listOf(
        legacy(
            "builtin_zombie_normal", "最后两个正常人", AdventureGenre.ZOMBIE, "zombie", listOf("老周", "小陈"),
            "演技大赏", "寻找同类", "广场体温普查", "最佳市民奖", "光明正大的异类", "老周的保温杯",
        ),
        legacy(
            "builtin_apocalypse_7h", "世界末日前的七小时", AdventureGenre.APOCALYPSE, "apocalypse", listOf("阿婆", "阿明"),
            "清空心愿单", "慢走熟悉日常", "紫金极光夜", "最后一碗热红豆沙", "极光下的私人放映厅", "零点零一秒的明天",
        ),
        legacy(
            "builtin_space_third", "多出来的一名乘客", AdventureGenre.SPACE, "space", listOf("小七"),
            "追踪系统日志", "潜入管道搜舱", "生态舱门后的呼吸", "毛茸茸的偷渡客", "来自旧航线的回声", "三份晚餐的约定",
        ),
        legacy(
            "builtin_comedy_hero", "勇者今天不上班", AdventureGenre.COMEDY, "comedy", listOf("老王", "小李"),
            "奇葩再就业", "上门找魔王算账", "日落催债与史诗考核", "魔王城合伙烤肠摊", "金牌全能事务所", "魔王城新房东",
        ),
        legacy(
            "builtin_horror_chatlog", "请勿打开聊天记录", AdventureGenre.HORROR, "horror", listOf("老林"),
            "逐条核对时间线", "反向试探未来", "零点十五分的敲门声", "改写明天的清晨", "门外的另一端", "双向暗号",
        ),
        legacy(
            "builtin_mystery_13th", "第十三位住客", AdventureGenre.MYSTERY, "mystery", listOf("老板娘", "阿哲", "老秦"),
            "核对客单与钥匙", "凌晨屏风蹲守", "停电凌晨的瓷勺声", "阁楼里的避雨少年", "留给旧友的座位", "泛黄的留影簿",
        ),
        legacy(
            "builtin_funny_bread", "关于我的同行者变成了面包这件事", AdventureGenre.FUNNY, "bread", listOf("老吴", "大橘"),
            "保鲜盒潜行求医", "厨房逆推配方", "后厨烤箱大危机", "完美复原与奶油味发梢", "蜂蜜保鲜膜续命计划", "大橘的报恩",
        ),
        legacy(
            "builtin_scifi_yesterday", "出售昨天", AdventureGenre.SCIFI, "scifi", listOf("苏姐", "小川"),
            "追查神秘买家", "与当铺谈判赎回", "回放暗房十分钟", "原封不动赎回昨天", "写下更好的今天", "来自未来的订单",
        ),
        legacy(
            "builtin_healing_lost", "遗失物品收容所", AdventureGenre.HEALING, "healing", listOf("阿婆", "小豆"),
            "帮小豆找回勇气", "听电话亭的回声", "十点前的认领台", "装回口袋的勇气", "终于说出口的话", "存下一颗新星星",
        ),
        legacy(
            "builtin_absurd_budget", "本世界经费不足", AdventureGenre.ABSURD, "absurd", listOf("小张", "老李"),
            "低成本硬核演完", "带头闯后台讨薪", "停服倒计时五分钟", "低成本神作杀青", "预算到账豪华版", "剧组新老板",
        ),
        legacy(
            AdventureBlueprint.LEGACY_CLOUD_ID, "云端城堡的最后一班列车", AdventureGenre.CLASSIC, "cloud_train", listOf("检票员"),
            "捷径跃云", "慢赏云桥", "第二声汽笛与检票口", "云海落日专列", "桥头共享融化的冰淇淋", "检票员的星光回程票",
        ),
    )

    fun restoredStory(id: String, title: String) = AdventureBlueprint(
        id = id,
        title = title,
        hook = "沿用这段奇遇已有的设定。",
        background = "根据已有对话延续地点、关系和情节，不另设开场。",
        goal = "继续完成此前约定的目标。",
    ).normalized()

    private fun legacy(
        id: String,
        title: String,
        genre: AdventureGenre,
        art: String,
        names: List<String>,
        branchA: String,
        branchB: String,
        core: String,
        endingA: String,
        endingB: String,
        hidden: String,
    ): AdventureBlueprint {
        val labels = mapOf(
            "branch_a" to "分支 A · $branchA",
            "branch_b" to "分支 B · $branchB",
            "core_event" to "核心事件 · $core",
            "ending_a" to "结局 A · $endingA",
            "ending_b" to "结局 B · $endingB",
            "ending_hidden" to "隐藏结局 · $hidden",
        )
        val restored = restoredStory(id, title)
        return restored.copy(
            genre = genre,
            genreLabel = genre.defaultLabel,
            npcs = names.map { AdventureNpc(it, "沿用此前的身份") },
            nodes = restored.nodes.map { node ->
                val label = labels[node.id] ?: return@map node
                node.copy(title = label, summary = label.substringAfter(" · "))
            },
            coverArtId = art,
            builtIn = true,
        )
    }
}
