package com.mijiadirect.coui.engine.voice

import java.util.Locale

object VoicePhonetics {
    private val WAKE_PREFIX_REGEX = Regex("^(?:嘿小布|你好小布|小布小布|小布助手|呼叫小布)[\\s,，。！!？?、：:]*")
    private val SHORT_XIAOBU_REGEX = Regex("^小布(?:[\\s,，。！!？?、：:]+|(?=(?:打开|开启|启动|开一下|开下|关闭|关掉|关上|关了|关一下|关下|熄灭|切换|反转|调|设|改|看|查|把|将|请|帮)))")
    private val TRAILING_PUNCT_REGEX = Regex("[\\s,，。！!？?、：:；;~～]+$")

    val EXPLICIT_PREFIXES = listOf("/米家 ", "/米家", "米家 ", "米家：", "米家:", "/mijia ")

    val ROOM_DIRECTION_NUMBER_GUARD = "东西南北上下前后左右内外大小0123456789"
    val PHONETIC_ANTONYM_GUARD_CHARS = "左右中上下前后内外东西南北大小主辅开关0123456789"

    private val HOMOPHONE_REPLACEMENTS: List<Pair<String, String>> = listOf(
        // Lighting
        "现行灯" to "线型灯", "线性灯" to "线型灯", "线形灯" to "线型灯",
        "线性" to "线型", "线形" to "线型",
        "桶灯" to "筒灯", "统灯" to "筒灯", "铜灯" to "筒灯", "同灯" to "筒灯",
        "灯袋" to "灯带", "灯代" to "灯带", "灯待" to "灯带",
        "西顶灯" to "吸顶灯", "吸鼎灯" to "吸顶灯", "吸定灯" to "吸顶灯", "戏顶灯" to "吸顶灯",
        "隔栅" to "格栅", "格珊" to "格栅", "格山" to "格栅",
        "掉灯" to "吊灯", "调灯" to "吊灯",
        "必灯" to "壁灯", "避灯" to "壁灯",
        "抬灯" to "台灯", "太灯" to "台灯",
        "设灯" to "射灯", "社灯" to "射灯",
        "鬼道灯" to "轨道灯", "归道灯" to "轨道灯",
        "野灯" to "夜灯", "叶灯" to "夜灯",
        "穿头灯" to "床头灯", "窗头灯" to "床头灯",
        "氛围等" to "氛围灯", "主等" to "主灯", "客等" to "客厅灯",
        // Rooms
        "悬关" to "玄关", "玄官" to "玄关", "选关" to "玄关", "旋关" to "玄关",
        "次握" to "次卧", "刺卧" to "次卧", "词卧" to "次卧", "此卧" to "次卧",
        "主握" to "主卧", "住卧" to "主卧", "煮卧" to "主卧",
        "客听" to "客厅", "可厅" to "客厅", "课厅" to "客厅",
        "书防" to "书房", "舒房" to "书房", "输房" to "书房",
        "厨防" to "厨房", "出房" to "厨房", "初房" to "厨房",
        "工位" to "公卫", "公位" to "公卫", "宫卫" to "公卫", "攻卫" to "公卫",
        "诸位" to "主卫", "主位" to "主卫", "住卫" to "主卫",
        "刺猬" to "次卫", "次位" to "次卫", "词卫" to "次卫",
        "客位" to "客卫", "可卫" to "客卫",
        "餐听" to "餐厅", "参厅" to "餐厅",
        "阳抬" to "阳台", "羊台" to "阳台", "样台" to "阳台",
        "洗首间" to "洗手间", "西手间" to "洗手间",
        "卫声间" to "卫生间", "位生间" to "卫生间", "未生间" to "卫生间",
        "衣帽建" to "衣帽间", "一帽间" to "衣帽间",
        "走郎" to "走廊", "奏廊" to "走廊",
        "过到" to "过道", "果道" to "过道",
        "儿通房" to "儿童房", "二童房" to "儿童房",
        // Appliances
        "玉霸" to "浴霸", "浴吧" to "浴霸", "预霸" to "浴霸", "遇霸" to "浴霸",
        "文香" to "蚊香", "闻香" to "蚊香", "温香" to "蚊香",
        "窗连" to "窗帘", "床帘" to "窗帘", "闯帘" to "窗帘",
        "沙帘" to "纱帘", "杀帘" to "纱帘",
        "空条" to "空调", "控调" to "空调",
        "风善" to "风扇", "封扇" to "风扇",
        "加诗器" to "加湿器", "家湿器" to "加湿器",
        "除诗机" to "除湿机", "初湿机" to "除湿机",
        "静化器" to "净化器", "进化器" to "净化器",
        "新风鸡" to "新风机", "心风机" to "新风机",
        "热睡器" to "热水器", "热岁器" to "热水器",
        "取暖起" to "取暖器",
        "扫地鸡" to "扫地机", "扫地级" to "扫地机",
        "插作" to "插座", "茶座" to "插座",
        "排插" to "排插", "拍插" to "排插",
        "摄象机" to "摄像机", "射像机" to "摄像机",
        "亮衣架" to "晾衣架", "量衣架" to "晾衣架",
        "地暖" to "地暖", "低暖" to "地暖",
        "挡位" to "档位", "一挡" to "一档", "二挡" to "二档", "三挡" to "三档", "四挡" to "四档", "1挡" to "1档", "2挡" to "2档", "3挡" to "3档", "4挡" to "4档",
    )

    // 86 phonetic equivalence groups for fuzzy homophone matching
    private val PHONETIC_GROUPS: List<String> = listOf(
        "玄悬旋选宣轩", "关官观管冠馆", "客可课刻克", "厅听亭庭停挺",
        "主住煮助柱注", "次刺词此瓷慈", "卧握沃窝", "卫位未味胃喂",
        "公工宫攻功供", "书舒输叔蔬", "房防妨仿访放", "厨出初除储",
        "餐参残蚕惨", "阳羊样洋扬养", "台抬太态泰", "走奏租组祖",
        "廊郎朗浪狼", "过果国锅郭", "道到倒导盗稻", "浴玉预遇育域",
        "霸吧巴八把爸", "筒桶统铜同童", "灯登等邓凳", "带袋代待戴贷",
        "吸西希息系戏", "顶鼎定订丁", "线现献限县仙", "型形行兴星醒",
        "格隔阁歌哥", "栅珊山删闪扇", "射设社涉摄舍", "吊掉调钓",
        "壁必避闭碧币", "床窗闯创", "头投透偷", "夜野叶业页爷",
        "轨鬼归贵规桂", "窗闯创", "帘连联莲怜脸", "纱沙杀啥厦",
        "空控恐孔", "调条跳挑", "风封峰丰蜂", "扇善山删闪",
        "加家佳嘉夹", "湿诗师失狮", "除初厨储处", "净静进近镜",
        "化话画花华", "器起气汽齐", "机鸡级积基", "热惹",
        "水岁睡税", "取去曲驱", "暖卵", "扫骚嫂",
        "地低底弟第", "插茶查察差", "座作坐做左", "排拍牌派",
        "蚊文闻温问", "香乡箱相想", "门闷们", "锁所索缩",
        "洗西希息", "手首守寿瘦", "间建见件健", "生声升胜省",
        "衣一依医伊", "帽冒茂毛猫", "儿二尔耳", "童同铜统桶",
        "电店点典垫", "视是市室事", "音因阴引印", "箱香乡相想",
        "冰兵并病柄", "柜贵规归桂", "鱼于余雨宇", "缸刚钢港岗",
        "路陆录鹿露", "由游油优友", "网往王旺望", "晾亮量凉粮",
        "架家加佳价", "暖软",
    )

    private val CHAR_TO_PHONETIC_BUCKET: Map<Char, Int> = buildMap {
        PHONETIC_GROUPS.forEachIndexed { idx, group ->
            group.forEach { ch -> putIfAbsent(ch, idx) }
        }
    }

    private val RESERVED_NON_ROOM_TOKENS = setOf(
        "打开", "开启", "启动", "关闭", "关掉", "关上", "关了", "熄灭", "切换", "反转",
        "调到", "设为", "设置", "调高", "调低", "调亮", "调暗", "调暖", "调冷",
        "亮度", "色温", "温度", "湿度", "风速", "音量", "开合", "模式", "状态",
        "所有", "全部", "全屋", "整屋", "全家", "米家", "灯光", "开关",
    )

    fun sanitizeIncomingQuery(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""
        // Unwrap embedded user utterance from Breeno internal LLM routing prompts
        if (text.contains("这是本地助手的意图判断") ||
            text.contains("设备空间当前可见设备") ||
            text.contains("仅返回一个JSON") ||
            (text.contains("用户原文") && text.contains("\"kind\":\"route\""))
        ) {
            extractEmbeddedUserUtterance(text)?.let { text = it }
        }
        text = WAKE_PREFIX_REGEX.replace(text, "")
        text = SHORT_XIAOBU_REGEX.replace(text, "")
        text = TRAILING_PUNCT_REGEX.replace(text, "")
        return text.trim()
    }

    private fun extractEmbeddedUserUtterance(prompt: String): String? {
        val m = Regex("用户原文[：: ]*[\"「『]?([^\"」』\\n\\r]+)[\"」』]?").find(prompt)
        return m?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun stripExplicitPrefix(sanitized: String): Pair<Boolean, String> {
        val lower = sanitized.lowercase(Locale.ROOT)
        for (prefix in EXPLICIT_PREFIXES) {
            if (lower.startsWith(prefix.lowercase(Locale.ROOT))) {
                return true to sanitized.substring(prefix.length).trim()
            }
        }
        return false to sanitized
    }

    fun normalizeVoiceQuery(raw: String): String {
        var s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return ""
        s = s.replace("打开一下", "打开")
            .replace("开启一下", "开启")
            .replace("开一下", "开下")
            .replace("关闭一下", "关闭")
            .replace("关一下", "关下")
            .replace("调一下", "调")
            .replace("设一下", "设")
            .replace("一下", "")
        s = s.replace("亮一点", "调亮").replace("暗一点", "调暗")
            .replace("高一点", "调高").replace("低一点", "调低")
            .replace("暖一点", "调暖").replace("冷一点", "调冷")
            .replace("响一点", "大声").replace("轻一点", "小声")
        s = Regex("一点点|一丢丢|一些").replace(s, "")
        s = Regex("一点(?!\\d)").replace(s, "")
        // Strip filler words & punctuation while keeping decimal dots and %
        s = s.replace(Regex("(?<!\\d)\\.(?!\\d)"), "")
        s = s.replace(Regex("[\\s,，。！!？?、：:；;\"'“”‘’()（）\\[\\]【】<>《》—\\-_~～的把将给儿吧呀啊哦呢嘛呗唉哟请帮我麻烦]"), "")
        s = convertLargeChineseNumerals(s)
        s = convertChineseNumerals(s)
        s = Regex("百分之(\\d+(?:\\.\\d+)?)").replace(s, "$1%")
        s = Regex("(\\d)点(\\d)").replace(s, "$1.$2")
        s = s.replace("打关", "关闭")
            .replace("开关闭", "关闭")
            .replace("关闭开", "关闭")
        s = canonicalizeVoiceHomophones(s)
        return s
    }

    fun canonicalizeVoiceHomophones(input: String): String {
        var out = input
        for ((wrong, right) in HOMOPHONE_REPLACEMENTS) {
            if (out.contains(wrong)) out = out.replace(wrong, right)
        }
        return out
    }

    fun convertLargeChineseNumerals(input: String): String {
        val digitMap = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2,
            '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        val pattern = Regex("[一二两三四五六七八九][千百][零〇一二两三四五六七八九十百]*")
        return pattern.replace(input) { m ->
            val token = m.value
            var total = 0
            var cur = 0
            var lastUnit = 0
            for (ch in token) {
                when (ch) {
                    '千' -> {
                        total += (if (cur == 0) 1 else cur) * 1000
                        cur = 0
                        lastUnit = 1000
                    }
                    '百' -> {
                        total += (if (cur == 0) 1 else cur) * 100
                        cur = 0
                        lastUnit = 100
                    }
                    '十' -> {
                        total += (if (cur == 0) 1 else cur) * 10
                        cur = 0
                        lastUnit = 10
                    }
                    '零', '〇' -> {
                        cur = 0
                        lastUnit = 0
                    }
                    else -> {
                        val d = digitMap[ch]
                        if (d != null) cur = d
                    }
                }
            }
            if (cur > 0) {
                // Colloquial shorthand: 四千五 -> 4500, 两百五 -> 250
                total += when (lastUnit) {
                    1000 -> cur * 100
                    100 -> cur * 10
                    else -> cur
                }
            }
            total.toString()
        }
    }

    fun convertChineseNumerals(input: String): String {
        val digitMap = mapOf(
            '零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2,
            '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        // First handle 十 compounds (十, 十五, 二十, 二十六)
        var s = Regex("([一二两三四五六七八九])?十([一二两三四五六七八九])?").replace(input) { m ->
            val tens = m.groupValues[1].firstOrNull()?.let { digitMap[it] } ?: 1
            val ones = m.groupValues[2].firstOrNull()?.let { digitMap[it] } ?: 0
            (tens * 10 + ones).toString()
        }
        // Then convert isolated numeric digits adjacent to numeric units or keywords
        val sb = StringBuilder(s.length)
        for (i in s.indices) {
            val ch = s[i]
            val d = digitMap[ch]
            if (d != null && shouldConvertSingleChineseDigit(s, i)) {
                sb.append(d)
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun shouldConvertSingleChineseDigit(s: String, idx: Int): Boolean {
        val ch = s[idx]
        val next = s.getOrNull(idx + 1)
        val prev = s.getOrNull(idx - 1)
        if (next in listOf('度', '档', '点', '%', 'k', '分', '秒', '路', '键', '号')) return true
        if (prev in listOf('到', '为', '成', '第', '高', '低', '加', '减', '升', '降', '点', '之')) return true
        if (prev?.isDigit() == true || next?.isDigit() == true) return true
        // Preserve idiomatic words like 一下, 一半, 一起, 两边
        if (ch == '一' && next in listOf('半', '起', '般', '直', '致')) return false
        return false
    }

    fun phoneticCharEquals(a: Char, b: Char, guardChars: String): Boolean {
        if (a == b) return true
        if (a in guardChars || b in guardChars) return false
        val ba = CHAR_TO_PHONETIC_BUCKET[a] ?: return false
        val bb = CHAR_TO_PHONETIC_BUCKET[b] ?: return false
        return ba == bb
    }

    fun phoneticRoomNameEquals(a: String, b: String): Boolean {
        if (a.length != b.length || a.length < 2) return false
        for (i in a.indices) {
            if (!phoneticCharEquals(a[i], b[i], ROOM_DIRECTION_NUMBER_GUARD)) return false
        }
        return true
    }

    fun phoneticDeviceNameEquals(a: String, b: String): Boolean {
        if (a.length != b.length || a.length < 2) return false
        for (i in a.indices) {
            if (!phoneticCharEquals(a[i], b[i], PHONETIC_ANTONYM_GUARD_CHARS)) return false
        }
        return true
    }

    fun canonicalizeQueryRoomsByPhonetics(
        normQuery: String,
        roomNames: Collection<String>,
        deviceNames: Collection<String>,
    ): Pair<String, Boolean> {
        val cleanRooms = roomNames.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.length in 2..4 }
            .distinct()
        if (cleanRooms.isEmpty()) return normQuery to false
        val cleanDevNames = deviceNames.map { it.trim().lowercase(Locale.ROOT) }

        var result = normQuery
        var rewritten = false
        for (n in listOf(4, 3, 2)) {
            if (result.length < n) continue
            var i = 0
            while (i <= result.length - n) {
                val sub = result.substring(i, i + n)
                if (sub in RESERVED_NON_ROOM_TOKENS || sub in cleanRooms || cleanDevNames.any { it.contains(sub) }) {
                    i++
                    continue
                }
                val matches = cleanRooms.filter { phoneticRoomNameEquals(sub, it) }
                if (matches.size == 1) {
                    result = result.substring(0, i) + matches[0] + result.substring(i + n)
                    rewritten = true
                    i += n
                } else {
                    i++
                }
            }
        }
        return result to rewritten
    }
}
