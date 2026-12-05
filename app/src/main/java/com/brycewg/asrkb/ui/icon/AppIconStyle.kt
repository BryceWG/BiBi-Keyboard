/**
 * 应用图标造型预设：常规款与十二生肖。
 *
 * 归属模块：ui/icon
 * 造型与背景色的每个组合对应一个 launcher alias，别名由 [aliasClass] 拼接。
 */
package com.brycewg.asrkb.ui.icon

import androidx.annotation.StringRes
import com.brycewg.asrkb.R

internal enum class AppIconStyle(
    val id: String,
    val aliasSuffix: String,
    @param:StringRes val labelRes: Int
) {
    Classic("classic", "", R.string.settings_app_icon_style_classic),
    Rat("rat", "Rat", R.string.settings_app_icon_style_rat),
    Ox("ox", "Ox", R.string.settings_app_icon_style_ox),
    Tiger("tiger", "Tiger", R.string.settings_app_icon_style_tiger),
    Rabbit("rabbit", "Rabbit", R.string.settings_app_icon_style_rabbit),
    Dragon("dragon", "Dragon", R.string.settings_app_icon_style_dragon),
    Snake("snake", "Snake", R.string.settings_app_icon_style_snake),
    Horse("horse", "Horse", R.string.settings_app_icon_style_horse),
    Goat("goat", "Goat", R.string.settings_app_icon_style_goat),
    Monkey("monkey", "Monkey", R.string.settings_app_icon_style_monkey),
    Rooster("rooster", "Rooster", R.string.settings_app_icon_style_rooster),
    Dog("dog", "Dog", R.string.settings_app_icon_style_dog),
    Pig("pig", "Pig", R.string.settings_app_icon_style_pig);

    companion object {
        fun fromId(id: String): AppIconStyle = entries.firstOrNull { it.id == id } ?: Classic
    }
}
