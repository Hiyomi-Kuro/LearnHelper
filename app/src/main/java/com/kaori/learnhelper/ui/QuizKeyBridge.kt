package com.kaori.learnhelper.ui

object QuizKeyBridge {
    var onPrev: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    var active: Boolean = false
}
