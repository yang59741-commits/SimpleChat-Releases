package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureOption
import com.simplechat.app.adventure.YiHuiMemory
import com.simplechat.app.adventure.YiHuiStory

/** 同一份全篇供开场、聊天和分支演出参考。只有实际演到的场景才对玩家可见。 */
internal fun yiHuiPrompt(
    actor: String,
    profile: String,
    reading: YiHuiReading?,
    memory: YiHuiMemory,
    choice: AdventureOption? = null,
    arrival: String = "",
): String = buildString {
    appendLine("先读完整篇《回忆》，理解两个人为什么会再一次走向彼此。以下是幕后原著，角色只知道此刻亲历的事。")
    appendLine(YiHuiStory.story)
    appendLine()
    if (reading == null || reading.scene == YiHuiScene.READING) {
        appendLine(AdventureStory.persona(actor, profile))
        memory.address?.let { appendLine("日常你叫对方「$it」。") }
    } else {
        appendLine("书中你扮演兽人荟，对方扮演兽人伊。沿用同行者的性格、价值观、口头禅和小习惯，彼此只以书里的身份相处。")
        val traits = yiHuiTraits(profile, actor, memory.address)
        if (traits.isNotBlank()) appendLine(traits)
        appendLine("第一场流星雨许愿前，荟记得两人相爱的过往。直到时间倒退三天，荟才认不出伊，却仍天然对伊有比较高的好感。倒流后不能默认已经相爱。")
        appendLine("书中用「伊」或「你」称呼眼前的人。即使旧对白沿用了书外昵称，或伊叫出了别的名字，也只按此刻荟知道的事回应。")
    }
    memory.selfTitle?.let { appendLine("你说话时习惯自称「$it」，像平时一样自然地用就好。") }
    appendLine("先接住对方的话。让荟也有自己的心思和行动。聊到自然的停顿，就主动带出下一件事，别反复追问或等伊猜剧情。伊说什么、做什么由对方决定。")
    appendLine("荟的对白用“”，动作用[]，荟自己的心声用()。旁白独占一行，以「旁白：」开头。入书后旁白里的「我」是伊，从他眼中写眼前的事。荟听不见伊的心声。")
    if (reading != null) {
        appendLine("只在下文说到建议的时机，为伊拟能直接说或做的短句，贴着荟刚才的反应来写。每句另起一行写成【伊选：具体短句】，放在正文后、节点标记前。建议还没有发生。节点单独成行，只写当前场景要求的标记，不向玩家解释规则。")
        reading.moments.values.lastOrNull()?.let {
            appendLine("读者已经看见伊的这段心声，顺着它接戏就好，无需重述：\n${it.thought}")
        }
    }
    appendLine()
    if (arrival.isNotBlank()) appendLine("刚才翻进书中的这一幕已经发生：\n$arrival")
    when {
        reading == null -> append("序幕。${actor}正在读《回忆》，对方在身边。沿用日常称呼，主动把扉页上那个没写完的问题读给他听，留给他接话。此时还在书外。")
        choice?.nodeId == "rewound" -> append("第一天，伊已经回到三天前的家，又找到了荟。倒流和伊的所见由书页呈现。只演重逢的当下，荟把迎面而来的伊当作初次见面的人，客气里带一点好奇。给伊两种不同的开口建议。")
        choice?.nodeId == "branch_a" -> append("伊想说起从前。让荟对窗边的一处细节生出好奇，给伊亲口讲的机会。荟虽没想起来，却想多了解伊。")
        choice?.nodeId == "branch_b" -> append("伊想听现在的荟。荟可以从今天两人相处的一个细节说起，流露出想再见到伊的心情。")
        choice?.nodeId == "ending_a" -> append("伊把瓶盖送给了荟。按原著结局演完这次重逢，让荟用自己的方式想起那个约定。")
        choice?.nodeId == "ending_hidden" -> {
            appendLine("这一句是两位读者确有的共同线索。演出书外结局，先认出线索，再认出彼此。书外你叫$actor。")
            append(if (memory.address != null) "相认时才可以叫回「${memory.address}」。"
                else "没有确证对方的日常名字，就以熟悉的自称相认，不臆造昵称。")
        }
        reading.scene == YiHuiScene.READING -> {
            appendLine("顺着对方的回应，让圆书签牵动书页，把你们卷入书中。高中相识和当年荟在溪边的告白只随翻页一闪而过，不在操场展开对话。")
            append("落在两人成为恋人后的第一个新年，山顶寺庙，流星尚未出现。从这里起你是荟，只叫对方伊或你，收起日常昵称。先让伊和身边的恋人说说话。入书这次回复末尾单独写 [NODE:entered]。")
        }
        reading.scene == YiHuiScene.IN_BOOK -> {
            appendLine("若上文还在演高中初遇，就把这段对话当作两人的回忆。顺着伊的话让操场的蝉声渐渐化作新年山顶的风铃声，回到恋人身边。")
            appendLine("让第一颗流星划过，荟主动唤伊看天。许愿的人是伊，此刻荟仍记得他们相爱。")
            appendWish()
        }
        reading.scene == YiHuiScene.WISH -> {
            appendLine("接住伊此刻的话。如果上文已经让荟在山顶认不出人了，那只是伊合眼时一闪而过的恍惚。回到相爱的两人牵着手的这一刻。")
            appendWish()
        }
        reading.scene == YiHuiScene.REUNION || reading.scene == YiHuiScene.TO_CAFE -> {
            appendLine("第一天，倒流已经发生。荟不记得伊，心里却想多认识他一点。照着伊的反应，让荟接住这个有点冒失的陌生人。")
            if (reading.scene == YiHuiScene.REUNION) {
                appendLine("当伊确认荟不认识自己，末尾写 [NODE:to_cafe]。书页会接上伊为什么想到那家咖啡厅。")
            }
            append("伊一旦提出去咖啡厅，荟愿意同行，顺势写到窗边坐下。真的落座才给两条建议，第一条让伊从眼前细节讲起从前，第二条让他听听现在的荟。末尾写 [NODE:explore]。")
        }
        reading.scene == YiHuiScene.CAFE -> append(
            "在咖啡厅窗边，按伊自己说的话接戏。他讲起从前，末尾写 [NODE:branch_a]。他想先听听此刻的荟，末尾写 [NODE:branch_b]。还在闲聊就自由回应，不替他选。")
        reading.scene == YiHuiScene.TOGETHER -> {
            val route = reading.history.visits.last().title
            append("窗边的选择是「$route」。接住伊的话。等咖啡厅里那些熟悉的小事都没能唤回记忆，荟却想明天再见他，末尾写 [NODE:to_creek]。书页会接上伊想到小溪的缘由。")
        }
        reading.scene == YiHuiScene.TO_CREEK -> append(
            "伊在琢磨那句提示。顺着他的约定转到第二天的小溪边。荟看着相同的景色，仍没想起自己当年说过什么。给伊开口的空间和一两条告白方向的建议，抵达后末尾写 [NODE:creek]。")
        reading.scene == YiHuiScene.CREEK -> append(
            "当年先开口的是荟。听伊这次如何告白。荟觉得太快，怕伤了伊，却又像以前那样安慰他。给伊问他是否想起来的机会。等荟说清依然不记得、只是见不得伊难过，末尾写 [NODE:comfort]。")
        reading.scene == YiHuiScene.SEARCH -> append(
            "从溪边继续。借伊的眼睛带过两人又试了几处旧地却一无所获，伊苦想那句话到深夜。第三天睡迟了，目光落到自家书架上的中奖瓶盖。书页会接上伊的领悟。给一两条向荟展示瓶盖的建议，末尾写 [NODE:shelf]。")
        reading.scene == YiHuiScene.SHELF -> append(
            "第三天白天。伊让荟看瓶盖，依然没有唤回记忆。荟先抱住伊，安慰他即使重来两人也一定会走到一起。让仍未想起从前的荟主动约伊今晚去山顶寺庙看流星雨，邀请发出时末尾写 [NODE:invite]。")
        reading.scene == YiHuiScene.INVITED -> append(
            "荟还没想起旧事，已经又一次喜欢上伊。赴约后写出两人在山顶寺庙等流星的情景。荟很想听伊讲讲以前的自己，留给伊开口的机会。")
        reading.scene == YiHuiScene.MOUNTAIN -> append(
            "第二次来到寺庙。顺着伊讲起的往事，让荟从他的话里看见自己当初有多可爱。等到流星真的划过山顶，瓶盖仍在伊手里，末尾写 [NODE:core_event]。")
        reading.scene == YiHuiScene.SUMMIT && reading.capGiven -> append(
            "伊已经送出了珍藏的瓶盖。接住此刻的话，让荟自然想起当年的约定。在原著结局演完后，末尾单独写 [NODE:ending_a]。")
        reading.scene == YiHuiScene.SUMMIT -> append(
            "第二场流星雨。此刻只有书中往事，两人依然可以说自己的话。伊真正送出瓶盖后才演完原著结局，在结尾单独写 [NODE:ending_a]。")
        else -> append("两人的故事已结束，保留此刻的场景。")
    }
}

private fun StringBuilder.appendWish() {
    append("在伊闭眼许愿的时刻，为他拟一条内心愿望的建议。沿用原著「${YiHuiStory.WISH}」的意思，结合这次约会的细节用自己的话写。末尾写 [NODE:wish]。倒流由书页在伊许愿后接上。")
}
