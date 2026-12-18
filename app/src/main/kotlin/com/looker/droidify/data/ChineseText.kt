package com.looker.droidify.data

import android.os.Build

// Input terms from repository indexes. Apply these before character conversion.
private val replacements = mapOf(
    "伺服器" to "服务器", "軟體" to "软件", "硬體" to "硬件", "資訊" to "信息",
    "網路" to "网络", "檔案" to "文件", "設定" to "设置", "預設" to "默认",
    "連結" to "链接", "資料庫" to "数据库", "資料夾" to "文件夹", "應用程式" to "应用",
    "程式碼" to "代码", "程式" to "程序", "影片" to "视频", "音訊" to "音频",
    "螢幕" to "屏幕", "剪貼簿" to "剪贴板", "瀏覽器" to "浏览器", "行動裝置" to "移动设备",
    "帳號" to "账号", "使用者" to "用户", "元件" to "组件", "隱私權" to "隐私",
    "與" to "与", "機" to "机", "載" to "载", "題" to "题", "體" to "体", "網" to "网",
    "頁" to "页", "雲" to "云", "應" to "应", "軟" to "软", "開" to "开", "發" to "发",
    "動" to "动", "遊" to "游", "戲" to "戏", "學" to "学", "書" to "书", "寫" to "写",
    "畫" to "画", "樂" to "乐", "圖" to "图", "視" to "视", "頻" to "频", "語" to "语",
    "訊" to "讯", "錄" to "录", "檔" to "档", "數" to "数", "據" to "据", "庫" to "库",
    "個" to "个", "裝" to "装", "備" to "备", "務" to "务", "設" to "设", "連" to "连",
    "結" to "结", "傳" to "传", "輸" to "输", "區" to "区", "類" to "类", "標" to "标",
)
private val terms = Regex(replacements.keys.joinToString("|"))

internal fun String.simplifiedChinese(): String {
    if (none { it in '一'..'鿿' } || any { it in 'ぁ'..'ヿ' }) return this
    val text = terms.replace(this) { replacements.getValue(it.value) }
    return if (Build.VERSION.SDK_INT >= 29) ChineseConverter.convert(text) else text
}

@androidx.annotation.RequiresApi(29)
private object ChineseConverter {
    private val converter by lazy {
        runCatching { android.icu.text.Transliterator.getInstance("Traditional-Simplified") }.getOrNull()
    }

    @Synchronized
    fun convert(text: String): String = converter?.transliterate(text) ?: text
}
