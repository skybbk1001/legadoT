package io.legado.app.ui.main.my

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.preference.Preference
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.databinding.FragmentMyConfigBinding
import io.legado.app.help.config.ThemeConfig
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.prefs.NameListPreference
import io.legado.app.lib.prefs.SwitchPreference
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.lib.theme.primaryColor
import io.legado.app.service.AutoTaskService
import io.legado.app.service.McpService
import io.legado.app.service.ServiceFloatingCapsuleManager
import io.legado.app.service.WebService
import io.legado.app.ui.about.AboutActivity
import io.legado.app.ui.about.ReadRecordActivity
import io.legado.app.ui.autoTask.AutoTaskActivity
import io.legado.app.ui.book.bookmark.AllBookmarkActivity
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.book.toc.rule.TxtTocRuleActivity
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.dict.rule.DictRuleActivity
import io.legado.app.ui.file.FileManageActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.replace.ReplaceRuleActivity
import io.legado.app.utils.LogUtils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.openUrl
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding

class MyFragment() : BaseFragment(R.layout.fragment_my_config), MainFragmentInterface {

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentMyConfigBinding::bind)

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        setSupportToolbar(binding.titleBar.toolbar)
        val fragmentTag = "prefFragment"
        var preferenceFragment = childFragmentManager.findFragmentByTag(fragmentTag)
        if (preferenceFragment == null) preferenceFragment = MyPreferenceFragment()
        childFragmentManager.beginTransaction()
            .replace(R.id.pre_fragment, preferenceFragment, fragmentTag).commit()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu) {
        menuInflater.inflate(R.menu.main_my, menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem) {
        when (item.itemId) {
            R.id.menu_help -> showHelp("appHelp")
        }
    }

    /**
     * 配置
     */
    class MyPreferenceFragment : PreferenceFragment(),
        SharedPreferences.OnSharedPreferenceChangeListener {

        private var pendingFloatingCapsulePermission = false

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            pendingFloatingCapsulePermission =
                savedInstanceState?.getBoolean("pendingFloatingCapsulePermission") == true
            addPreferencesFromResource(R.xml.pref_main)
            findPreference<SwitchPreference>("webService")?.onLongClick {
                if (!WebService.isRun) {
                    return@onLongClick false
                }
                context?.selector(arrayListOf("复制地址", "浏览器打开")) { _, i ->
                    when (i) {
                        0 -> context?.sendToClip(it.summary.toString())
                        1 -> context?.openUrl(it.summary.toString())
                    }
                }
                true
            }
            observeEventSticky<String>(EventBus.WEB_SERVICE) {
                findPreference<SwitchPreference>(PreferKey.webService)?.let {
                    it.isChecked = WebService.isRun
                    it.summary = if (WebService.isRun) {
                        WebService.hostAddress
                    } else {
                        getString(R.string.web_service_desc)
                    }
                }
            }
            findPreference<SwitchPreference>(PreferKey.mcpService)?.let {
                it.isChecked = McpService.isRun
                it.summary = mcpServiceSummary()
            }
            observeEventSticky<String>(EventBus.MCP_SERVICE) {
                findPreference<SwitchPreference>(PreferKey.mcpService)?.let {
                    it.isChecked = McpService.isRun
                    it.summary = mcpServiceSummary()
                }
                refreshFloatingCapsulePreference()
            }
            findPreference<SwitchPreference>(PreferKey.serviceFloatingCapsule)?.let {
                it.setOnPreferenceChangeListener { _, newValue ->
                    val enabled = newValue as Boolean
                    if (!enabled) {
                        putPrefBoolean(PreferKey.serviceFloatingCapsule, false)
                        ServiceFloatingCapsuleManager.sync(requireContext().applicationContext)
                        refreshFloatingCapsulePreference()
                        return@setOnPreferenceChangeListener false
                    }
                    if (Settings.canDrawOverlays(requireContext())) {
                        putPrefBoolean(PreferKey.serviceFloatingCapsule, true)
                        ServiceFloatingCapsuleManager.sync(requireContext().applicationContext)
                        refreshFloatingCapsulePreference()
                        return@setOnPreferenceChangeListener false
                    }
                    showFloatingCapsulePermissionDialog()
                    false
                }
            }
            observeEventSticky<Boolean>(EventBus.SERVICE_FLOATING_CAPSULE) {
                refreshFloatingCapsulePreference()
            }
            findPreference<NameListPreference>(PreferKey.themeMode)?.let {
                it.setOnPreferenceChangeListener { _, _ ->
                    view?.post {
                        ThemeConfig.applyDayNight(requireContext())
                        ServiceFloatingCapsuleManager.onConfigurationChanged(requireContext().applicationContext)
                    }
                    true
                }
            }
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            listView.setEdgeEffectColor(primaryColor)
        }

        override fun onResume() {
            super.onResume()
            preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
            if (pendingFloatingCapsulePermission) {
                pendingFloatingCapsulePermission = false
                if (Settings.canDrawOverlays(requireContext())) {
                    putPrefBoolean(PreferKey.serviceFloatingCapsule, true)
                    ServiceFloatingCapsuleManager.sync(requireContext().applicationContext)
                }
            }
            refreshFloatingCapsulePreference()
        }

        override fun onPause() {
            preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
            super.onPause()
        }

        override fun onSaveInstanceState(outState: Bundle) {
            outState.putBoolean("pendingFloatingCapsulePermission", pendingFloatingCapsulePermission)
            super.onSaveInstanceState(outState)
        }

        override fun onSharedPreferenceChanged(
            sharedPreferences: SharedPreferences?,
            key: String?
        ) {
            when (key) {
                PreferKey.webService -> {
                    if (requireContext().getPrefBoolean("webService")) {
                        WebService.start(requireContext())
                    } else {
                        WebService.stop(requireContext())
                    }
                }
                PreferKey.mcpService -> {
                    if (requireContext().getPrefBoolean(PreferKey.mcpService)) {
                        McpService.start(requireContext())
                    } else {
                        McpService.stop(requireContext())
                    }
                }
                PreferKey.autoTaskService -> {
                    if (requireContext().getPrefBoolean(PreferKey.autoTaskService)) {
                        AutoTaskService.start(requireContext())
                    } else {
                        AutoTaskService.stop(requireContext())
                    }
                    refreshFloatingCapsulePreference()
                }
                PreferKey.serviceFloatingCapsule -> {
                    ServiceFloatingCapsuleManager.sync(requireContext().applicationContext)
                    refreshFloatingCapsulePreference()
                }

                "recordLog" -> LogUtils.upLevel()
            }
        }

        override fun onPreferenceTreeClick(preference: Preference): Boolean {
            when (preference.key) {
                "bookSourceManage" -> startActivity<BookSourceActivity>()
                "replaceManage" -> startActivity<ReplaceRuleActivity>()
                "dictRuleManage" -> startActivity<DictRuleActivity>()
                "txtTocRuleManage" -> startActivity<TxtTocRuleActivity>()
                "autoTaskManage" -> startActivity<AutoTaskActivity>()
                "bookmark" -> startActivity<AllBookmarkActivity>()
                "setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.OTHER_CONFIG)
                }

                "web_dav_setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.BACKUP_CONFIG)
                }

                "theme_setting" -> startActivity<ConfigActivity> {
                    putExtra("configTag", ConfigTag.THEME_CONFIG)
                }

                "fileManage" -> startActivity<FileManageActivity>()
                "readRecord" -> startActivity<ReadRecordActivity>()
                "about" -> startActivity<AboutActivity>()
                "exit" -> activity?.finish()
            }
            return super.onPreferenceTreeClick(preference)
        }

        private fun mcpServiceSummary(): String {
            if (!McpService.isRun) {
                return getString(R.string.mcp_service_desc)
            }
            val token = McpService.ensureToken()
            val masked = if (token.length > 8) token.take(8) + "…" else token
            return McpService.hostAddress + "\n" + getString(R.string.mcp_token_hint, masked)
        }

        private fun refreshFloatingCapsulePreference() {
            findPreference<SwitchPreference>(PreferKey.serviceFloatingCapsule)?.let { preference ->
                val enabled = getPrefBoolean(PreferKey.serviceFloatingCapsule)
                val hasPermission = Settings.canDrawOverlays(requireContext())
                preference.isChecked = enabled
                preference.summary = when {
                    !enabled -> getString(R.string.service_floating_capsule_summary_off)
                    !hasPermission -> getString(R.string.service_floating_capsule_summary_no_permission)
                    ServiceFloatingCapsuleManager.isShowing() ->
                        getString(R.string.service_floating_capsule_summary_showing)
                    else -> getString(R.string.service_floating_capsule_summary_waiting)
                }
            }
        }

        private fun showFloatingCapsulePermissionDialog() {
            alert(
                R.string.service_floating_capsule_permission_title,
                R.string.service_floating_capsule_permission_message
            ) {
                positiveButton(R.string.dialog_setting) {
                    pendingFloatingCapsulePermission = true
                    openOverlayPermissionSettings()
                }
                negativeButton(R.string.dialog_cancel)
            }
        }

        private fun openOverlayPermissionSettings() {
            val context = requireContext()
            val packageUri = Uri.parse("package:${context.packageName}")
            val overlayIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
            val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            try {
                startActivity(overlayIntent)
            } catch (_: Exception) {
                try {
                    startActivity(detailsIntent)
                } catch (_: Exception) {
                    pendingFloatingCapsulePermission = false
                }
            }
        }

    }
}
