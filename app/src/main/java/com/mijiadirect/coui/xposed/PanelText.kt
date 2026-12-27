package com.mijiadirect.coui.xposed

// Host processes cannot resolve application resource IDs. Translate display labels only.
internal data class PanelText(private val language: Int) {
    operator fun invoke(label: String): String {
        if (language == 0) return label
        return when (label) {
            "全部设备" -> if (language == 1) "All devices" else "全部裝置"
            "米家直连" -> if (language == 1) "Mijia Direct" else "米家直連"
            "打开面板 ↗" -> if (language == 1) "Open panel ↗" else "打開面板 ↗"
            "切换" -> if (language == 1) "Toggle " else "切換"
            "控制失败，请稍後重试" -> if (language == 1) "Control failed. Try again." else "控制失敗，請稍後重試"
            "在线" -> if (language == 1) "Online" else "在線"
            "离线" -> if (language == 1) "Offline" else "離線"
            "已开启" -> if (language == 1) "On" else "已開啟"
            "已关闭" -> if (language == 1) "Off" else "已關閉"
            "米家" -> if (language == 1) "Xiaomi Home" else label
            "刷新设备状态" -> if (language == 1) "Refresh" else "重新整理裝置狀態"
            "恢复默认开关方向" -> if (language == 1) "Reset switch direction" else "恢復預設開關方向"
            "反转开关方向" -> if (language == 1) "Reverse switch direction" else "反轉開關方向"
            "在悬浮面板中打开" -> if (language == 1) "Open panel" else "在懸浮面板中打開"
            "复制型号与设备 ID" -> if (language == 1) "Copy model and device ID" else "復制型號與裝置 ID"
            "恢复已隐藏的开关" -> if (language == 1) "Restore hidden switches" else "恢復已隱藏的開關"
            "已复制设备信息" -> if (language == 1) "Device details copied" else "已復制裝置資訊"
            "关闭" -> if (language == 1) "Close" else "關閉"
            "更多选项" -> if (language == 1) "More options" else "更多選項"
            "设备离线" -> if (language == 1) "Offline" else "裝置離線"
            "在线监测" -> if (language == 1) "Monitoring" else "在線監測"
            "在线就绪" -> if (language == 1) "Ready" else "在線就緒"
            "电源未同步" -> if (language == 1) "Power unknown" else "電源未同步"
            "设置失败，正在刷新" -> if (language == 1) "Failed. Refreshing…" else "設定失敗，正在重新整理"
            "刷新" -> if (language == 1) "Refresh" else "重新整理"
            "电源" -> if (language == 1) "Power" else "電源"
            "悬浮实况" -> if (language == 1) "Live" else "懸浮實況"
            "刷新状态" -> if (language == 1) "Refresh" else "重新整理狀態"
            "设备当前离线" -> if (language == 1) "Device offline" else "裝置當前離線"
            "请检查设备供电或 Wi-Fi 连接状态，恢复在线後可点击上方刷新。" -> if (language == 1) "Check power and Wi-Fi, then refresh." else "請檢查裝置供電或 Wi-Fi 連接狀態，恢復在線後可點擊上方重新整理。"
            "近 24 小时变化" -> if (language == 1) "Last 24 hours" else "近 24 小時變化"
            "温度" -> if (language == 1) "Temperature" else "溫度"
            "湿度" -> if (language == 1) "Humidity" else "濕度"
            "分路开关" -> if (language == 1) "Channels" else "分路開關"
            "一键总控（全开 / 全关）" -> if (language == 1) "All channels" else "一鍵總控（全開 / 全關）"
            "分路控制未完成" -> if (language == 1) "Channel control failed" else label
            "未同步" -> if (language == 1) "Not synced" else label
            "功能开关" -> if (language == 1) "Switches" else "功能開關"
            "快捷指令" -> if (language == 1) "Actions" else label
            "执行失败" -> if (language == 1) "Action failed" else "執行失敗"
            "通用设置" -> if (language == 1) "General" else "通用設定"
            "定时关机" -> if (language == 1) "Sleep timer" else "定時關機"
            "模块定时关机" -> if (language == 1) "Sleep timer" else "模塊定時關機"
            "15分" -> if (language == 1) "15 min" else label
            "30分" -> if (language == 1) "30 min" else label
            "1小时" -> if (language == 1) "1 h" else "1小時"
            "2小时" -> if (language == 1) "2 h" else "2小時"
            "恒湿" -> if (language == 1) "Constant" else "恒濕"
            "档位" -> if (language == 1) "Level" else "檔位"
            "恒湿保护开关" -> if (language == 1) "Humidity protection" else "恒濕保護開關"
            "过湿保护开关" -> if (language == 1) "Overhumidity protection" else "過濕保護開關"
            "提示音开关" -> if (language == 1) "Sounds" else "提示音開關"
            "指示灯" -> if (language == 1) "Indicator" else "指示燈"
            "模式" -> if (language == 1) "Mode" else label
            "目标湿度" -> if (language == 1) "Target humidity" else "目標濕度"
            "相对湿度" -> if (language == 1) "Relative humidity" else "相對濕度"
            "无人" -> if (language == 1) "Vacant" else "無人"
            "有人" -> if (language == 1) "Occupied" else label
            "电池电量" -> if (language == 1) "Battery" else "電池電量"
            "电量" -> if (language == 1) "Battery" else "電量"
            "正常" -> if (language == 1) "Normal" else label
            "开关" -> if (language == 1) "Switch" else "開關"
            "照明" -> if (language == 1) "Light" else label
            "空调" -> if (language == 1) "Air conditioner" else "空調"
            "风扇" -> if (language == 1) "Fan" else "風扇"
            "窗帘" -> if (language == 1) "Curtain" else "窗簾"
            "开窗器" -> if (language == 1) "Window opener" else "開窗器"
            "空气净化器" -> if (language == 1) "Air purifier" else "空氣凈化器"
            "加湿器" -> if (language == 1) "Humidifier" else "加濕器"
            "除湿机" -> if (language == 1) "Dehumidifier" else "除濕機"
            "取暖器" -> if (language == 1) "Heater" else label
            "浴霸" -> if (language == 1) "Bath heater" else label
            "热水器" -> if (language == 1) "Water heater" else "熱水器"
            "扫地机" -> if (language == 1) "Vacuum" else "掃地機"
            "电视" -> if (language == 1) "Television" else "電視"
            "音箱" -> if (language == 1) "Speaker" else label
            "摄像机控制" -> if (language == 1) "Camera control" else "攝像機控制"
            "童锁" -> if (language == 1) "Physical controls locked" else "童鎖"
            "提示音" -> if (language == 1) "Alarm" else label
            "环境监测" -> if (language == 1) "Environment" else "環境監測"
            "温湿度传感器" -> if (language == 1) "Temperature humidity sensor" else "溫濕度傳感器"
            "人在传感器" -> if (language == 1) "Occupancy sensor" else "人在傳感器"
            "人体传感器" -> if (language == 1) "Motion sensor" else "人體傳感器"
            "门窗传感器" -> if (language == 1) "Magnet sensor" else "門窗傳感器"
            "水浸传感器" -> if (language == 1) "Submersion sensor" else "水浸傳感器"
            "用电统计" -> if (language == 1) "Power consumption" else "用電統計"
            "电池" -> if (language == 1) "Battery" else "電池"
            "门锁" -> if (language == 1) "Lock" else "門鎖"
            "夜灯" -> if (language == 1) "Night light" else "夜燈"
            "风暖浴霸" -> if (language == 1) "Ptc bath heater" else "風暖浴霸"
            "新风机" -> if (language == 1) "Air fresh" else "新風機"
            "亮度" -> if (language == 1) "Brightness" else label
            "色温" -> if (language == 1) "Color temperature" else "色溫"
            "颜色" -> if (language == 1) "Color" else "顏色"
            "色彩模式" -> if (language == 1) "Color mode" else label
            "饱和度" -> if (language == 1) "Saturability" else "飽和度"
            "目标温度" -> if (language == 1) "Target temperature" else "目標溫度"
            "风速档位" -> if (language == 1) "Fan level" else "風速檔位"
            "风速" -> if (language == 1) "Speed level" else "風速"
            "无级风速" -> if (language == 1) "Stepless fan level" else "無級風速"
            "左右扫风" -> if (language == 1) "Horizontal swing" else "左右掃風"
            "上下扫风" -> if (language == 1) "Vertical swing" else "上下掃風"
            "左右摆头角度" -> if (language == 1) "Horizontal angle" else "左右擺頭角度"
            "上下摆头角度" -> if (language == 1) "Vertical angle" else "上下擺頭角度"
            "睡眠模式" -> if (language == 1) "Sleep mode" else label
            "节能模式" -> if (language == 1) "Eco" else "節能模式"
            "辅热" -> if (language == 1) "Heater" else "輔熱"
            "负离子" -> if (language == 1) "Anion" else "負離子"
            "紫外杀菌" -> if (language == 1) "Uv" else "紫外殺菌"
            "窗帘控制" -> if (language == 1) "Motor control" else "窗簾控制"
            "目标位置" -> if (language == 1) "Target position" else "目標位置"
            "当前位置" -> if (language == 1) "Current position" else "當前位置"
            "电机反转" -> if (language == 1) "Motor reverse" else "電機反轉"
            "音量" -> if (language == 1) "Volume" else label
            "静音" -> if (language == 1) "Mute" else "靜音"
            "工作状态" -> if (language == 1) "Status" else "工作狀態"
            "故障码" -> if (language == 1) "Fault" else "故障碼"
            "通电默认状态" -> if (language == 1) "Default power on state" else "通電預設狀態"
            "防闪烁" -> if (language == 1) "Anti flicker" else "防閃爍"
            "光照度" -> if (language == 1) "Illumination" else label
            "人在状态" -> if (language == 1) "Occupancy status" else "人在狀態"
            "无人判定时间" -> if (language == 1) "No one determine time" else "無人判定時間"
            "有人持续时间" -> if (language == 1) "Has someone duration" else "有人持續時間"
            "无人持续时间" -> if (language == 1) "No one duration" else "無人持續時間"
            "门窗状态" -> if (language == 1) "Contact state" else "門窗狀態"
            "浸水状态" -> if (language == 1) "Submersion state" else "浸水狀態"
            "当前功率" -> if (language == 1) "Electric power" else "當前功率"
            "电压" -> if (language == 1) "Voltage" else "電壓"
            "电流" -> if (language == 1) "Electric current" else "電流"
            "累计电量" -> if (language == 1) "Power consumption" else "累計電量"
            "运行时长" -> if (language == 1) "Working time" else "運行時長"
            "延时关闭" -> if (language == 1) "Off delay time" else "延時關閉"
            "延时时间" -> if (language == 1) "Delay time" else "延時時間"
            "夜视模式" -> if (language == 1) "Night shot" else "夜視模式"
            "录像模式" -> if (language == 1) "Recording mode" else "錄像模式"
            "移动追踪" -> if (language == 1) "Motion tracking" else "移動追蹤"
            "微光全彩" -> if (language == 1) "Glimmer full color" else label
            "信号源" -> if (language == 1) "Input control" else "信號源"
            "清扫模式" -> if (language == 1) "Sweep type" else "清掃模式"
            "吸力档位" -> if (language == 1) "Suction level" else "吸力檔位"
            "拖地水量" -> if (language == 1) "Sweep water output" else label
            "地毯增压" -> if (language == 1) "Carpet press" else "地毯增壓"
            "灵动开关" -> if (language == 1) "Flex switch" else "靈動開關"
            "转无线开关" -> if (language == 1) "Decouple mode" else "轉無線開關"
            "自动" -> if (language == 1) "Auto" else "自動"
            "制冷" -> if (language == 1) "Cool" else label
            "制热" -> if (language == 1) "Heat" else "制熱"
            "除湿" -> if (language == 1) "Dry" else "除濕"
            "送风" -> if (language == 1) "Fan" else "送風"
            "睡眠" -> if (language == 1) "Sleep" else label
            "安静" -> if (language == 1) "Quiet" else "安靜"
            "低档" -> if (language == 1) "Low" else "低檔"
            "中档" -> if (language == 1) "Medium" else "中檔"
            "高档" -> if (language == 1) "High" else "高檔"
            "强力" -> if (language == 1) "Strong" else "強力"
            "强劲" -> if (language == 1) "Turbo" else "強勁"
            "最爱" -> if (language == 1) "Favorite" else "最愛"
            "日光" -> if (language == 1) "Day" else label
            "温馨" -> if (language == 1) "Warmth" else "溫馨"
            "阅读" -> if (language == 1) "Reading" else "閱讀"
            "影院" -> if (language == 1) "Tv" else label
            "观影" -> if (language == 1) "Movie" else "觀影"
            "电脑" -> if (language == 1) "Computer" else "電腦"
            "会客" -> if (language == 1) "Hospitality" else "會客"
            "娱乐" -> if (language == 1) "Entertainment" else "娛樂"
            "打开" -> if (language == 1) "Open" else "打開"
            "暂停" -> if (language == 1) "Pause" else "暫停"
            "停止" -> if (language == 1) "Stop" else label
            "待机" -> if (language == 1) "Idle" else "待機"
            "运行中" -> if (language == 1) "Busy" else "運行中"
            "充电中" -> if (language == 1) "Charging" else "充電中"
            "清扫中" -> if (language == 1) "Sweeping" else "清掃中"
            "默认" -> if (language == 1) "Default" else "預設"
            "开启" -> if (language == 1) "On" else "開啟"
            "断电记忆" -> if (language == 1) "Memory" else "斷電記憶"
            "有线模式" -> if (language == 1) "Wired" else "有線模式"
            "单扫" -> if (language == 1) "Sweep" else "單掃"
            "单拖" -> if (language == 1) "Mop" else "單拖"
            "开始清扫" -> if (language == 1) "Start sweep" else "開始清掃"
            "停止清扫" -> if (language == 1) "Stop sweeping" else "停止清掃"
            "开始回充" -> if (language == 1) "Start charge" else "開始回充"
            "开始拖地" -> if (language == 1) "Start mop" else "開始拖地"
            "开始扫拖" -> if (language == 1) "Vacuum and mop" else "開始掃拖"
            "播放" -> if (language == 1) "Play" else label
            "下一首" -> if (language == 1) "Next" else label
            "上一首" -> if (language == 1) "Previous" else label
            "播报文字" -> if (language == 1) "Play text" else "播報文字"
            "执行指令" -> if (language == 1) "Execute text directive" else "執行指令"
            "定位设备" -> if (language == 1) "Identify" else "定位裝置"
            "出粮" -> if (language == 1) "Dispense food" else "出糧"
            "同步中…" -> if (language == 1) "Syncing…" else label
            "暂无记录" -> if (language == 1) "No readings" else "暫無紀錄"
            "正在获取 24 小时历史曲线…" -> if (language == 1) "Loading history…" else "正在取得歷史資料…"
            "暂无历史数据" -> if (language == 1) "No history" else "暫無歷史資料"
            else -> label
        }
    }
}
