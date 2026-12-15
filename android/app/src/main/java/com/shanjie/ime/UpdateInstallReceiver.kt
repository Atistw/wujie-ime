package com.shanjie.ime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching {
                        context.startActivity(confirmIntent)
                        UpdateStatusBus.postStatus("已開啟系統安裝確認視窗，請點選「更新」。")
                    }.onFailure {
                        UpdateStatusBus.postStatus("無法開啟系統安裝視窗：${it.message ?: it.javaClass.simpleName}")
                    }
                } else {
                    UpdateStatusBus.postStatus("系統未回傳安裝確認視窗，請改用瀏覽器下載安裝。")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                UpdateStatusBus.postStatus("更新安裝完成！")
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                UpdateStatusBus.postStatus("已取消安裝更新。")
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                UpdateStatusBus.postStatus("簽章與目前安裝版本不一致，請先移除舊版再安裝新版。")
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                UpdateStatusBus.postStatus("裝置儲存空間不足，無法安裝更新。")
            }
            else -> {
                val detail = if (rawMsg.isNotBlank()) "（$rawMsg）" else ""
                UpdateStatusBus.postStatus("安裝失敗，狀態碼 $status$detail")
            }
        }
    }
}
