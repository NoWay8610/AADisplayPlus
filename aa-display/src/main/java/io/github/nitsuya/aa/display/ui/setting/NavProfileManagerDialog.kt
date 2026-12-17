package io.github.nitsuya.aa.display.ui.setting

import android.content.Context
import android.content.pm.PackageInfo
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.nav.NavCapturedSample
import io.github.nitsuya.aa.display.nav.NavNotificationParser
import io.github.nitsuya.aa.display.nav.NavProfile
import io.github.nitsuya.aa.display.nav.NavProfileMatcher
import io.github.nitsuya.aa.display.nav.NavProfileStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NavProfileManagerDialog {

    private data class InstalledPackageInfo(
        val appLabel: String?,
        val versionCode: Long?,
        val versionName: String?,
    )

    fun show(context: Context) {
        val profiles = NavProfileStore.getAllProfiles(context)
        val samples = NavProfileStore.getCapturedSamples(context)
        val samplesByPkg = samples.groupBy { it.packageName }

        val items = profiles.map { profile ->
            val installed = queryPackage(context, profile.packageName)
            val versionMatch = if (installed.versionCode != null || installed.versionName != null) {
                if (NavProfileMatcher.matchesVersion(profile, installed.versionCode, installed.versionName)) {
                    "一致"
                } else {
                    "対象外"
                }
            } else {
                "未インストール"
            }
            val verText = if (installed.versionName != null && installed.versionCode != null) {
                "v${installed.versionName} (${installed.versionCode})"
            } else {
                "-"
            }
            val srcTag = if (profile.source == NavProfile.SOURCE_BUILTIN) "内蔵" else "取得"
            val stateTag = if (profile.enabled) "有効" else "無効"
            val sampleCount = samplesByPkg[profile.packageName]?.size ?: 0
            "${profile.displayName} [$srcTag/$stateTag]\n" +
                "${profile.packageName}\n" +
                "適用: ${NavProfileMatcher.formatVersionScope(profile)} ($versionMatch) / 端末: $verText / 履歴:${sampleCount}件"
        }

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.pref_car_nav_profile_manager_title)

        if (items.isEmpty()) {
            builder.setMessage(R.string.nav_manager_empty)
        } else {
            builder.setItems(items.toTypedArray()) { _, which ->
                showProfileActions(context, profiles[which])
            }
        }

        val unprofiledPkgs = samplesByPkg.keys.filter { pkg ->
            profiles.none { it.packageName == pkg }
        }
        if (unprofiledPkgs.isNotEmpty()) {
            builder.setNeutralButton(R.string.nav_manager_generate_unregistered) { _, _ ->
                showGenerateFromUnregisteredDialog(context, unprofiledPkgs, samplesByPkg)
            }
        }
        if (samples.isNotEmpty()) {
            builder.setNegativeButton(R.string.nav_manager_clear_all_samples) { _, _ ->
                NavProfileStore.clearCapturedSamples(context)
                Toast.makeText(context, R.string.nav_manager_samples_cleared, Toast.LENGTH_SHORT).show()
                show(context)
            }
        }
        builder.setPositiveButton(android.R.string.ok, null)
        builder.show()
    }

    private fun showProfileActions(context: Context, profile: NavProfile) {
        val installed = queryPackage(context, profile.packageName)
        val pkgSamples = NavProfileStore.getCapturedSamples(context, profile.packageName)
        val isBuiltin = profile.source == NavProfile.SOURCE_BUILTIN

        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions.add(
            (if (profile.enabled) "無効にする" else "有効にする") to {
                NavProfileStore.setProfileEnabled(context, profile.id, !profile.enabled)
                show(context)
            }
        )
        actions.add(
            "対象バージョンを指定 (${NavProfileMatcher.formatVersionScope(profile)})" to {
                showVersionScopeDialog(context, profile, installed)
            }
        )
        actions.add(
            "取得サンプルを確認 (${pkgSamples.size}件)" to {
                showSamplesDialog(context, profile.displayName, pkgSamples) {
                    showProfileActions(context, profile)
                }
            }
        )
        if (pkgSamples.isNotEmpty()) {
            actions.add(
                "取得サンプルから自動定義を生成" to {
                    val generated = NavNotificationParser.generateAutoProfile(
                        packageName = profile.packageName,
                        displayName = installed.appLabel ?: profile.displayName,
                        versionCode = installed.versionCode ?: pkgSamples.firstOrNull()?.versionCode,
                        versionName = installed.versionName ?: pkgSamples.firstOrNull()?.versionName,
                        samples = pkgSamples,
                    )
                    NavProfileStore.upsertUserProfile(context, generated)
                    Toast.makeText(context, R.string.nav_manager_profile_generated, Toast.LENGTH_SHORT).show()
                    show(context)
                }
            )
            actions.add(
                "このアプリの取得サンプルを削除" to {
                    NavProfileStore.clearCapturedSamples(context, profile.packageName)
                    Toast.makeText(context, R.string.nav_manager_samples_cleared, Toast.LENGTH_SHORT).show()
                    show(context)
                }
            )
        }
        if (isBuiltin) {
            actions.add(
                "内蔵設定のバージョン変更を初期化" to {
                    NavProfileStore.resetBuiltinOverride(context, profile.id)
                    show(context)
                }
            )
        } else {
            actions.add(
                "このプロファイルを削除" to {
                    NavProfileStore.deleteUserProfile(context, profile.id)
                    Toast.makeText(context, R.string.nav_manager_profile_deleted, Toast.LENGTH_SHORT).show()
                    show(context)
                }
            )
        }

        val labels = actions.map { it.first }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle("${profile.displayName} (${profile.packageName})")
            .setItems(labels) { _, idx ->
                actions[idx].second.invoke()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> show(context) }
            .show()
    }

    private fun showVersionScopeDialog(
        context: Context,
        profile: NavProfile,
        installed: InstalledPackageInfo,
    ) {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        options.add(
            "全バージョン許可（制限なし）" to {
                NavProfileStore.updateVersionConstraint(context, profile.id, null, null, null)
                show(context)
            }
        )
        if (!installed.versionName.isNullOrBlank()) {
            options.add(
                "現在のバージョン名に固定 (v${installed.versionName})" to {
                    NavProfileStore.updateVersionConstraint(context, profile.id, null, null, installed.versionName)
                    show(context)
                }
            )
        }
        if (installed.versionCode != null) {
            options.add(
                "現在の versionCode 以上 (${installed.versionCode}〜)" to {
                    NavProfileStore.updateVersionConstraint(context, profile.id, installed.versionCode, null, null)
                    show(context)
                }
            )
        }
        options.add(
            "versionCode 範囲を手入力 (min〜max)" to {
                showVersionRangeInputDialog(context, profile)
            }
        )

        MaterialAlertDialogBuilder(context)
            .setTitle("対象バージョン設定: ${profile.displayName}")
            .setItems(options.map { it.first }.toTypedArray()) { _, idx ->
                options[idx].second.invoke()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> showProfileActions(context, profile) }
            .show()
    }

    private fun showVersionRangeInputDialog(context: Context, profile: NavProfile) {
        val pad = (16 * context.resources.displayMetrics.density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val etMin = EditText(context).apply {
            hint = "最小 versionCode（空欄＝制限なし）"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(profile.minVersionCode?.toString() ?: "")
        }
        val etMax = EditText(context).apply {
            hint = "最大 versionCode（空欄＝制限なし）"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(profile.maxVersionCode?.toString() ?: "")
        }
        container.addView(etMin)
        container.addView(etMax)

        MaterialAlertDialogBuilder(context)
            .setTitle("versionCode 範囲指定")
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val minVal = etMin.text?.toString()?.trim()?.toLongOrNull()
                val maxVal = etMax.text?.toString()?.trim()?.toLongOrNull()
                if (minVal != null && maxVal != null && minVal > maxVal) {
                    Toast.makeText(context, R.string.nav_manager_invalid_range, Toast.LENGTH_SHORT).show()
                } else {
                    NavProfileStore.updateVersionConstraint(context, profile.id, minVal, maxVal, null)
                }
                show(context)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> showProfileActions(context, profile) }
            .show()
    }

    private fun showSamplesDialog(
        context: Context,
        title: String,
        samples: List<NavCapturedSample>,
        onClose: () -> Unit,
    ) {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val message = if (samples.isEmpty()) {
            "記録された通知サンプルはありません。\n「通知取得・自動解析モード」を ON にしてナビを起動すると記録されます。"
        } else {
            samples.take(10).joinToString("\n──────────\n") { s ->
                val t = fmt.format(Date(s.timestampMs))
                buildString {
                    append("[$t] v=${s.versionName ?: "-"} (${s.versionCode ?: "-"})\n")
                    if (!s.source.isNullOrBlank() || !s.matchedBy.isNullOrBlank()) {
                        append("source: ${s.source ?: "-"} / match: ${s.matchedBy ?: "-"}\n")
                    }
                    if (!s.title.isNullOrBlank()) append("title: ${s.title}\n")
                    if (!s.text.isNullOrBlank()) append("text: ${s.text}\n")
                    if (!s.subText.isNullOrBlank()) append("subText: ${s.subText}\n")
                    if (!s.bigText.isNullOrBlank()) append("bigText: ${s.bigText}\n")
                    if (!s.iconHash.isNullOrBlank()) append("iconHash: ${s.iconHash}\n")
                    if (!s.parsedSummary.isNullOrBlank()) append("解析: ${s.parsedSummary}")
                }.trimEnd()
            }
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("取得サンプル: $title")
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> onClose() }
            .show()
    }

    private fun showGenerateFromUnregisteredDialog(
        context: Context,
        packages: List<String>,
        samplesByPkg: Map<String, List<NavCapturedSample>>,
    ) {
        val labels = packages.map { pkg ->
            val info = queryPackage(context, pkg)
            val count = samplesByPkg[pkg]?.size ?: 0
            "${info.appLabel ?: pkg} ($pkg) [${count}件]"
        }.toTypedArray()

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.nav_manager_generate_unregistered)
            .setItems(labels) { _, idx ->
                val pkg = packages[idx]
                val pkgSamples = samplesByPkg[pkg].orEmpty()
                val info = queryPackage(context, pkg)
                val generated = NavNotificationParser.generateAutoProfile(
                    packageName = pkg,
                    displayName = info.appLabel ?: pkg,
                    versionCode = info.versionCode ?: pkgSamples.firstOrNull()?.versionCode,
                    versionName = info.versionName ?: pkgSamples.firstOrNull()?.versionName,
                    samples = pkgSamples,
                )
                NavProfileStore.upsertUserProfile(context, generated)
                Toast.makeText(context, R.string.nav_manager_profile_generated, Toast.LENGTH_SHORT).show()
                show(context)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> show(context) }
            .show()
    }

    private fun queryPackage(context: Context, packageName: String): InstalledPackageInfo {
        val pm = context.packageManager
        val pi: PackageInfo? = runCatching { pm.getPackageInfo(packageName, 0) }.getOrNull()
        val label = pi?.applicationInfo?.let { ai ->
            runCatching { pm.getApplicationLabel(ai).toString().takeIf { it.isNotBlank() } }.getOrNull()
        }
        return InstalledPackageInfo(
            appLabel = label,
            versionCode = pi?.longVersionCode,
            versionName = pi?.versionName,
        )
    }
}
