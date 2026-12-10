package dev.lily.app.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 「我的」页内部的二级页面。
 *
 * 同一时刻至多一个路由；钱包保留用户点击的起始页。
 * 这里只描述导航，不持有 Screen、Graph 或任何 Android 对象。
 */
internal sealed interface SettingsSubpage {
    data object Models : SettingsSubpage
    data object Skills : SettingsSubpage
    data object Mcp : SettingsSubpage
    data object Safety : SettingsSubpage
    data object Health : SettingsSubpage
    data object Device : SettingsSubpage
    data object Appearance : SettingsSubpage
    data object Image : SettingsSubpage
    data object Dialogue : SettingsSubpage
    data object Storage : SettingsSubpage
    data object Profile : SettingsSubpage
    data object MyPersonas : SettingsSubpage
    data object Trash : SettingsSubpage
    data object Wellbeing : SettingsSubpage
    data object Privacy : SettingsSubpage
    data object Update : SettingsSubpage

    /** [start] 是签到、钱包或商城等钱包容器的起跳页。 */
    data class Money(val start: MoneyStart) : SettingsSubpage
}

/** 设置首页可以直接进入的钱包起跳页；钱包内部的充值、商品页由 MoneyHub 继续管理。 */
internal enum class MoneyStart { CHECKIN, WALLET, MALL }

/** 设置首页与子页之间唯一的页面状态来源。 */
internal class SettingsRouter(initial: SettingsSubpage? = null) {
    private val _current = MutableStateFlow(initial)
    val current: StateFlow<SettingsSubpage?> = _current.asStateFlow()

    val isSubpage: Boolean get() = _current.value != null

    /** 打开新页面；已有页面时直接替换，避免多个布尔状态同时为 true。 */
    fun open(page: SettingsSubpage) {
        _current.value = page
    }

    /** 返回设置首页；已经在首页时保持 null。 */
    fun close() {
        _current.value = null
    }
}
