package com.simplechat.app.ui.common

/** 原系统 SpeechRecognizer 的按住说话入口。取消、松手提交与键盘争抢仍待真机验收。
 * 右上角实时语音通话使用豆包端到端实时语音（Seeduplex）与普通聊天朗读相同的语音配置。 */
const val VoiceInputEnabled = false

/** 消息菜单中的朗读入口。聊天页由 CloudSpeechOutputController 播放，
 * 设置页里的系统音色试听仍使用系统 TTS。 */
const val ReadAloudEnabled = true
