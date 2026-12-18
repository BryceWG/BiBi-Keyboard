package com.brycewg.asrkb.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** 设置页共用的全屏窗口，内容留白由各页的 Scaffold 和 WindowInsets 处理。 */
abstract class BaseActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowInsetsHelper.configureEdgeToEdge(window)
    }
}
