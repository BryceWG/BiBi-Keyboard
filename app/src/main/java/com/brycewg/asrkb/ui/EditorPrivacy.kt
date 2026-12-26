/**
 * 输入框上下文隐私过滤。
 *
 * 归属模块：ui
 */
package com.brycewg.asrkb.ui

internal object AccessibilityEditorPrivacy {
    private const val TYPE_MASK_CLASS = 0x0000000f
    private const val TYPE_MASK_VARIATION = 0x00000ff0
    private const val TYPE_CLASS_TEXT = 0x00000001
    private const val TYPE_CLASS_NUMBER = 0x00000002
    private const val TYPE_CLASS_PHONE = 0x00000003
    private const val TYPE_TEXT_VARIATION_URI = 0x00000010
    private const val TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020
    private const val TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0
    private const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
    private const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    private const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
    private const val TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010

    fun isEligible(
        isPassword: Boolean,
        inputType: Int,
        isAccessibilityDataSensitive: Boolean = false
    ): Boolean {
        if (isPassword || isAccessibilityDataSensitive) return false
        val inputClass = inputType and TYPE_MASK_CLASS
        val variation = inputType and TYPE_MASK_VARIATION
        if (inputClass == TYPE_CLASS_PHONE) return false
        if (inputClass == TYPE_CLASS_TEXT && variation in TEXT_PRIVATE_VARIATIONS) return false
        if (inputClass == TYPE_CLASS_TEXT && variation in TEXT_PASSWORD_VARIATIONS) return false
        if (inputClass == TYPE_CLASS_NUMBER && variation == TYPE_NUMBER_VARIATION_PASSWORD) return false
        return true
    }

    private val TEXT_PASSWORD_VARIATIONS = setOf(
        TYPE_TEXT_VARIATION_PASSWORD,
        TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        TYPE_TEXT_VARIATION_WEB_PASSWORD
    )

    private val TEXT_PRIVATE_VARIATIONS = setOf(
        TYPE_TEXT_VARIATION_URI,
        TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    )
}

internal object ExternalEditorPrivacy {
    private const val TYPE_MASK_CLASS = 0x0000000f
    private const val TYPE_MASK_VARIATION = 0x00000ff0
    private const val TYPE_CLASS_TEXT = 0x00000001
    private const val TYPE_CLASS_NUMBER = 0x00000002
    private const val TYPE_CLASS_PHONE = 0x00000003
    private const val TYPE_TEXT_VARIATION_URI = 0x00000010
    private const val TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020
    private const val TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0
    private const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
    private const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    private const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
    private const val TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010
    private const val IME_FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

    fun isEligible(inputType: Int, imeOptions: Int): Boolean {
        if (imeOptions and IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
        val inputClass = inputType and TYPE_MASK_CLASS
        val variation = inputType and TYPE_MASK_VARIATION
        if (inputClass == TYPE_CLASS_PHONE) return false
        if (inputClass == TYPE_CLASS_TEXT && variation in TEXT_PRIVATE_VARIATIONS) return false
        if (inputClass == TYPE_CLASS_TEXT && variation in TEXT_PASSWORD_VARIATIONS) return false
        if (inputClass == TYPE_CLASS_NUMBER && variation == TYPE_NUMBER_VARIATION_PASSWORD) return false
        return inputClass != 0
    }

    private val TEXT_PASSWORD_VARIATIONS = setOf(
        TYPE_TEXT_VARIATION_PASSWORD,
        TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        TYPE_TEXT_VARIATION_WEB_PASSWORD
    )

    private val TEXT_PRIVATE_VARIATIONS = setOf(
        TYPE_TEXT_VARIATION_URI,
        TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    )
}
