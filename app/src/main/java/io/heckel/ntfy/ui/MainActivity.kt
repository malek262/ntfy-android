package io.heckel.ntfy.ui

import android.Manifest
import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
import android.text.Editable
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.PopupMenu
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.heckel.ntfy.BuildConfig
import io.heckel.ntfy.R
import io.heckel.ntfy.app.Application
import io.heckel.ntfy.db.ALERT_MODE_USE_GLOBAL
import io.heckel.ntfy.db.AUTO_CLEAR_USE_GLOBAL
import io.heckel.ntfy.db.ConnectionDetails
import io.heckel.ntfy.db.ConnectionState
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.firebase.FirebaseMessenger
import io.heckel.ntfy.msg.ApiService
import io.heckel.ntfy.msg.DownloadManager
import io.heckel.ntfy.msg.DownloadType
import io.heckel.ntfy.msg.NotificationDispatcher
import io.heckel.ntfy.msg.NotificationService
import io.heckel.ntfy.msg.Poller
import io.heckel.ntfy.service.SubscriberService
import io.heckel.ntfy.service.SubscriberServiceManager
import io.heckel.ntfy.util.Log
import io.heckel.ntfy.util.PRIORITY_HIGH
import io.heckel.ntfy.util.PRIORITY_MAX
import io.heckel.ntfy.util.SUBSCRIPTION_ICONS
import io.heckel.ntfy.util.decodeMessage
import io.heckel.ntfy.util.displayName
import io.heckel.ntfy.util.formatDateShort
import io.heckel.ntfy.util.isDarkThemeOn
import io.heckel.ntfy.util.isIgnoringBatteryOptimizations
import io.heckel.ntfy.util.isNetworkAvailable
import io.heckel.ntfy.util.maybeSplitTopicUrl
import io.heckel.ntfy.util.randomSubscriptionId
import io.heckel.ntfy.util.shortUrl
import io.heckel.ntfy.util.splitTags
import io.heckel.ntfy.util.topicShortUrl
import io.heckel.ntfy.work.DeleteWorker
import io.heckel.ntfy.work.PollWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date
import java.util.concurrent.TimeUnit
import androidx.core.content.FileProvider
import androidx.core.view.size
import androidx.core.view.get
import androidx.core.net.toUri

class MainActivity : AppCompatActivity(), AddFragment.SubscribeListener, NotificationFragment.NotificationSettingsListener {
    private val viewModel by viewModels<SubscriptionsViewModel> {
        SubscriptionsViewModelFactory((application as Application).repository)
    }
    private val repository by lazy { (application as Application).repository }
    private val api by lazy { ApiService(this) }
    private val poller by lazy { Poller(api, repository) }
    private val messenger = FirebaseMessenger()

    // UI elements
    private lateinit var menu: Menu
    private lateinit var mainListContainer: SwipeRefreshLayout
    private lateinit var groupsList: RecyclerView
    private lateinit var feedAdapter: HomeFeedAdapter
    private var cardPrefsSignature = 0
    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var statusBell: ImageView
    private lateinit var searchInput: EditText
    private lateinit var searchClear: View
    private lateinit var pinnedCard: View
    private lateinit var pinnedViews: HomeMessageViews
    private lateinit var channelFilter: TextView
    private lateinit var scopeLabel: TextView
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var footer: View
    private lateinit var bottomNav: View
    private lateinit var navInbox: View
    private lateinit var navUrgent: View
    private lateinit var navBehavior: View
    private lateinit var overflowButton: View

    // Inbox state
    private var channelId: Long? = null
    private var searchQuery: String = ""
    private var pinnedNotification: Notification? = null
    private var connectionErrorVisible = false

    private var importantOnly = false
    private val behaviorScreen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        when (result.resultCode) {
            BehaviorSettingsActivity.RESULT_INBOX -> selectDestination(false)
            BehaviorSettingsActivity.RESULT_IMPORTANT -> selectDestination(true)
        }
    }

    // Other stuff
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var workManager: WorkManager? = null // Context-dependent
    private var dispatcher: NotificationDispatcher? = null // Context-dependent
    private var appBaseUrl: String? = null // Context-dependent

    // Latest data, used to render the feed and the channel rows (which need both subscriptions
    // and notifications)
    private var subscriptions: List<Subscription> = emptyList()
    private var activeNotifications: List<Notification> = emptyList()
    private var connectionDetails: Map<String, ConnectionDetails> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        importantOnly = savedInstanceState?.getBoolean(STATE_IMPORTANT) ?: false
        channelId = savedInstanceState?.takeIf { it.containsKey(STATE_CHANNEL) }?.getLong(STATE_CHANNEL)

        Log.init(this) // Init logs in all entry points
        Log.d(TAG, "Create $this")

        // Dependencies that depend on Context
        workManager = WorkManager.getInstance(this)
        dispatcher = NotificationDispatcher(this, repository)
        appBaseUrl = getString(R.string.app_base_url)

        // Action bar
        val toolbarLayout = findViewById<AppBarLayout>(R.id.app_bar_drawer)
        val dynamicColors = repository.getDynamicColorsEnabled()
        val darkMode = isDarkThemeOn(this)
        val statusBarColor = Colors.statusBarNormal(this, dynamicColors, darkMode)
        val toolbarTextColor = Colors.toolbarTextColor(this, dynamicColors, darkMode)
        toolbarLayout.setBackgroundColor(statusBarColor)
        
        val toolbar = toolbarLayout.findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
        toolbar.setTitleTextColor(toolbarTextColor)
        toolbar.setNavigationIconTint(toolbarTextColor)
        toolbar.overflowIcon?.setTint(toolbarTextColor)
        setSupportActionBar(toolbar)
        title = "" // The header of the page carries the "ntfy" title
        
        // Set system status bar appearance
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars =
            Colors.shouldUseLightStatusBar(dynamicColors, darkMode)

        // The toolbar row is not shown on Home; its menu is reached through the header overflow.
        // The page therefore has to consume the status bar inset itself.
        val homeRoot = findViewById<View>(R.id.home_root)
        ViewCompat.setOnApplyWindowInsetsListener(homeRoot) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = systemBars.top)
            insets
        }

        // Connection state is independent of the global mute switch.
        findViewById<View>(R.id.home_logo).background = HomeShapes.rounded(
            this,
            12,
            ContextCompat.getColor(this, R.color.exec_accent_tint)
        )
        statusDot = findViewById(R.id.home_status_dot)
        statusDot.background = HomeShapes.dot()
        statusLabel = findViewById(R.id.home_status_label)
        statusBell = findViewById(R.id.home_status_bell)
        statusBell.setOnClickListener { onNotificationSettingsClick(enable = repository.getGlobalMutedUntil() != 0L) }
        findViewById<View>(R.id.home_history).setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        overflowButton = findViewById(R.id.home_overflow)
        overflowButton.setOnClickListener { showHomeOverflowMenu(it) }

        // Search field
        searchInput = findViewById(R.id.home_search_input)
        (searchInput.parent as View).background = HomeShapes.searchFieldBackground(this)
        searchClear = findViewById(R.id.home_search_clear)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                searchClear.isVisible = searchQuery.isNotEmpty()
                renderActiveFeed()
            }
        })
        searchClear.setOnClickListener {
            searchInput.setText("")
            searchQuery = ""
            searchClear.isVisible = false
            renderActiveFeed()
        }

        channelFilter = findViewById(R.id.home_channel_filter)
        scopeLabel = findViewById(R.id.home_scope)
        channelFilter.setOnClickListener { showChannelFilter() }
        findViewById<View>(R.id.home_clear_filter).setOnClickListener {
            channelId = null
            renderActiveFeed()
        }
        if (resources.configuration.fontScale > 1.2f || resources.configuration.screenWidthDp < 360) {
            scopeLabel.maxWidth = Design.dp(this, 124)
        }
        findViewById<View>(R.id.home_open_channel).setOnClickListener { channelId?.let(::openChannelScreen) }

        // Pinned urgent card
        pinnedCard = findViewById(R.id.home_pinned_card)
        pinnedCard.background = HomeShapes.urgentCardBackground(this)
        pinnedCard.clipToOutline = true
        pinnedCard.foreground = HomeShapes.ripple(this, 12)
        pinnedViews = HomeMessageViews(pinnedCard)
        if (resources.configuration.fontScale > 1.2f || resources.configuration.screenWidthDp < 360) {
            findViewById<LinearLayout>(R.id.home_pinned_actions).orientation = LinearLayout.VERTICAL
            listOf(R.id.home_pinned_acknowledge, R.id.home_pinned_takeover).forEachIndexed { index, id ->
                findViewById<View>(id).layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = index * Design.dp(this@MainActivity, 8) }
            }
        }
        pinnedCard.setOnClickListener {
            pinnedNotification?.let { notification -> MessageReaderSheet.show(supportFragmentManager, notification.id) }
        }
        findViewById<View>(R.id.home_pinned_acknowledge).setOnClickListener {
            pinnedNotification?.let { notification -> onAcknowledgeClick(notification) }
        }
        findViewById<View>(R.id.home_pinned_takeover).setOnClickListener {
            pinnedNotification?.let { notification -> openTakeover(notification) }
        }

        // Grouped list
        groupsList = findViewById(R.id.home_groups_list)
        groupsList.layoutManager = LinearLayoutManager(this)
        groupsList.isNestedScrollingEnabled = false
        feedAdapter = HomeFeedAdapter(
            { notification -> MessageReaderSheet.show(supportFragmentManager, notification.id) },
            { notification -> openChannelScreen(notification.subscriptionId) }
        )
        groupsList.adapter = feedAdapter

        // Empty state and end-of-list line
        emptyView = findViewById(R.id.home_empty)
        emptyTitle = findViewById(R.id.home_empty_title)
        emptySubtitle = findViewById(R.id.home_empty_subtitle)
        footer = findViewById(R.id.home_footer)

        findViewById<View>(R.id.home_subscribe).apply {
            contentDescription = getString(R.string.home_subscribe_channel)
            tooltipText = contentDescription
            setOnClickListener { onSubscribeButtonClick() }
        }
        overflowButton.tooltipText = overflowButton.contentDescription
        findViewById<View>(R.id.home_first_subscribe).setOnClickListener { onSubscribeButtonClick() }

        // Bottom navigation
        bottomNav = findViewById(R.id.home_bottom_nav)
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(bottom = systemBars.bottom)
            insets
        }
        navInbox = findViewById(R.id.home_nav_inbox)
        navUrgent = findViewById(R.id.home_nav_urgent)
        navBehavior = findViewById(R.id.home_nav_behavior)
        navInbox.setOnClickListener { selectDestination(false) }
        navUrgent.setOnClickListener { selectDestination(true) }
        navBehavior.setOnClickListener { behaviorScreen.launch(Intent(this, BehaviorSettingsActivity::class.java)) }
        updateBottomNav()

        // Swipe to refresh
        mainListContainer = findViewById(R.id.main_subscriptions_list_container)
        mainListContainer.setOnRefreshListener { refreshAllSubscriptions() }
        mainListContainer.setColorSchemeColors(Colors.swipeToRefreshColor(this))

        // Update Home sections based on viewModel (& its datasource/livedata)
        val noEntries: View = findViewById(R.id.main_no_subscriptions)

        viewModel.list().observe(this) {
            it?.let { subscriptions ->
                this.subscriptions = subscriptions
                if (subscriptions.none { it.id == channelId }) channelId = null
                if (subscriptions.isEmpty()) {
                    mainListContainer.visibility = View.GONE
                    noEntries.visibility = View.VISIBLE
                } else {
                    mainListContainer.visibility = View.VISIBLE
                    noEntries.visibility = View.GONE
                }
                renderActiveFeed()
                updateStatusChip()

                // Add scrub terms to log (in case it gets exported)
                subscriptions.forEach { s ->
                    Log.addScrubTerm(shortUrl(s.baseUrl), Log.TermType.Domain)
                    Log.addScrubTerm(s.topic)
                }

                // Update battery banner + WebSocket banner + websocket reconnect banner
                showHideBatteryBanner(subscriptions)
                showHideWebSocketBanner(subscriptions)
                showHideWebSocketReconnectBanner()
            }
        }

        repository.getActiveFeedLiveData().observe(this) { notifications ->
            activeNotifications = notifications ?: emptyList()
            renderActiveFeed()
        }

        // Add scrub terms to log (in case it gets exported) // FIXME this should be in Log.getFormatted
        repository.getUsersLiveData().observe(this) {
            it?.let { users ->
                users.forEach { u ->
                    Log.addScrubTerm(shortUrl(u.baseUrl), Log.TermType.Domain)
                    Log.addScrubTerm(u.username, Log.TermType.Username)
                    Log.addScrubTerm(u.password, Log.TermType.Password)
                }
            }
        }

        // Scrub terms for last topics // FIXME this should be in Log.getFormatted
        repository.getLastShareTopics().forEach { topicUrl ->
            maybeSplitTopicUrl(topicUrl)?.let {
                Log.addScrubTerm(shortUrl(it.first), Log.TermType.Domain)
                Log.addScrubTerm(shortUrl(it.second), Log.TermType.Term)
            }
        }

        // React to changes in instant delivery setting
        viewModel.listIdsWithInstantStatus().observe(this) {
            SubscriberServiceManager.refresh(this)
        }

        // Observe connection details and update menu item visibility
        repository.getConnectionDetailsLiveData().observe(this) { details ->
            connectionDetails = details ?: emptyMap()
            showHideConnectionErrorMenuItem(connectionDetails)
            updateStatusChip()
        }

        // Battery banner
        val batteryBanner = findViewById<View>(R.id.main_banner_battery) // Banner visibility is toggled in onResume()
        val dontAskAgainButton = findViewById<Button>(R.id.main_banner_battery_dontaskagain)
        val askLaterButton = findViewById<Button>(R.id.main_banner_battery_ask_later)
        val fixNowButton = findViewById<Button>(R.id.main_banner_battery_fix_now)
        dontAskAgainButton.setOnClickListener {
            batteryBanner.visibility = View.GONE
            repository.setBatteryOptimizationsRemindTime(Repository.BATTERY_OPTIMIZATIONS_REMIND_TIME_NEVER)
        }
        askLaterButton.setOnClickListener {
            batteryBanner.visibility = View.GONE
            repository.setBatteryOptimizationsRemindTime(System.currentTimeMillis() + ONE_DAY_MILLIS)
        }
        fixNowButton.setOnClickListener {
            try {
                Log.d(TAG, "package:$packageName".toUri().toString())
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        "package:$packageName".toUri()
                    )
                )
            } catch (_: ActivityNotFoundException) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
            // Hide, at least for now
            val batteryBanner = findViewById<View>(R.id.main_banner_battery)
            batteryBanner.visibility = View.GONE
        }

        // WebSocket banner
        val wsBanner = findViewById<View>(R.id.main_banner_websocket) // Banner visibility is toggled in onResume()
        val wsText = findViewById<TextView>(R.id.main_banner_websocket_text)
        val wsDismissButton = findViewById<Button>(R.id.main_banner_websocket_dontaskagain)
        val wsRemindButton = findViewById<Button>(R.id.main_banner_websocket_remind_later)
        val wsEnableButton = findViewById<Button>(R.id.main_banner_websocket_enable)
        wsText.movementMethod = LinkMovementMethod.getInstance() // Make links clickable
        wsDismissButton.setOnClickListener {
            wsBanner.visibility = View.GONE
            repository.setWebSocketRemindTime(Repository.WEBSOCKET_REMIND_TIME_NEVER)
        }
        wsRemindButton.setOnClickListener {
            wsBanner.visibility = View.GONE
            repository.setWebSocketRemindTime(System.currentTimeMillis() + ONE_DAY_MILLIS)
        }
        wsEnableButton.setOnClickListener {
            repository.setConnectionProtocol(Repository.CONNECTION_PROTOCOL_WS)
            SubscriberServiceManager(this).refresh()
            wsBanner.visibility = View.GONE

            // Maybe show WebSocketReconnectBanner
            showHideWebSocketReconnectBanner()
        }

        // WebSocket Reconnect banner
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val wsReconnectBanner = findViewById<View>(R.id.main_banner_websocket_reconnect)
            val wsReconnectText = findViewById<TextView>(R.id.main_banner_websocket_reconnect_text)
            val wsReconnectDismissButton = findViewById<Button>(R.id.main_banner_websocket_reconnect_dontaskagain)
            val wsReconnectRemindButton = findViewById<Button>(R.id.main_banner_websocket_reconnect_remind_later)
            val wsReconnectEnableButton = findViewById<Button>(R.id.main_banner_websocket_reconnect_enable)
            wsReconnectText.movementMethod = LinkMovementMethod.getInstance() // Make links clickable
            wsReconnectDismissButton.setOnClickListener {
                wsReconnectBanner.visibility = View.GONE
                repository.setWebSocketReconnectRemindTime(Repository.WEBSOCKET_RECONNECT_REMIND_TIME_NEVER)
            }
            wsReconnectRemindButton.setOnClickListener {
                wsReconnectBanner.visibility = View.GONE
                repository.setWebSocketReconnectRemindTime(System.currentTimeMillis() + ONE_DAY_MILLIS)
            }
            wsReconnectEnableButton.setOnClickListener {
                startActivity(Intent(ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            }
        }

        // Network state banner
        showHideNoNetworkBanner()
        val connectivityManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread { showHideNoNetworkBanner() }
            }
            override fun onLost(network: Network) {
                runOnUiThread { showHideNoNetworkBanner() }
            }
        }
        connectivityManager.registerDefaultNetworkCallback(networkCallback!!)

        // Hide links that lead to payments, see https://github.com/binwiederhier/ntfy/issues/1463
        val howToLink = findViewById<TextView>(R.id.main_how_to_link)
        howToLink.isVisible = BuildConfig.PAYMENT_LINKS_AVAILABLE

        // Create notification channels right away, so we can configure them immediately after installing the app
        dispatcher?.init()

        // Subscribe to control Firebase channel (so we can re-start the foreground service if it dies)
        messenger.subscribe(ApiService.CONTROL_TOPIC)

        // Darrkkkk mode
        AppCompatDelegate.setDefaultNightMode(repository.getDarkMode())

        // Background things
        schedulePeriodicPollWorker()
        schedulePeriodicServiceRestartWorker()
        schedulePeriodicDeleteWorker()

        // Permissions
        maybeRequestNotificationPermission()

        // FIXME 2026-05-04: Remove this migration after 1 month
        migrateSubscriptionIconsFromCache()
    }

    private fun maybeRequestNotificationPermission() {
        // Android 13 (SDK 33) requires that we ask for permission to post notifications
        // https://developer.android.com/develop/ui/views/notifications/notification-permission

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_DENIED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onResume() {
        super.onResume()
        updateBottomNav()
        showHideNotificationMenuItems()
        connectionDetails = repository.getConnectionDetails()
        showHideConnectionErrorMenuItem(connectionDetails)
        showHideNoNetworkBanner()
        renderActiveFeed() // Density/quick action preferences may have changed in settings
        // The lock-screen activity is singleTask. Offer recovery on return to this inbox only.
        val activityState = getSharedPreferences(PRIVATE_STATE_FILE, MODE_PRIVATE)
        activityState.getString(PENDING_ALERT_RECOVERY, null)?.let { id ->
            lifecycleScope.launch {
                val current = withContext(Dispatchers.IO) { repository.getNotification(id) }
                activityState.edit().remove(PENDING_ALERT_RECOVERY).apply()
                if (current != null && current.isAcknowledged && current.isArchived && !current.deleted) {
                    offerRestore(id)
                }
            }
        }
        updateStatusChip()
        // Rebind the cards when density, quick action or time format preferences changed in settings
        val signature = listOf(repository.getCardDensity(), repository.getCardQuickActions(), repository.getTimeFormat()).hashCode()
        if (signature != cardPrefsSignature) {
            cardPrefsSignature = signature
            if (this::feedAdapter.isInitialized) {
                feedAdapter.notifyDataSetChanged()
            }
        }
    }

    private fun showHideBatteryBanner(subscriptions: List<Subscription>) {
        val hasInstantSubscriptions = subscriptions.count { it.instant } > 0
        val batteryRemindTimeReached = repository.getBatteryOptimizationsRemindTime() < System.currentTimeMillis()
        val ignoringOptimizations = isIgnoringBatteryOptimizations(this@MainActivity)
        val showBanner = batteryRemindTimeReached && !ignoringOptimizations
        val batteryBanner = findViewById<View>(R.id.main_banner_battery)
        batteryBanner.visibility = if (showBanner) View.VISIBLE else View.GONE
        Log.d(TAG, "Battery: ignoring optimizations = $ignoringOptimizations (we want this to be true); instant subscriptions = $hasInstantSubscriptions; remind time reached = $batteryRemindTimeReached; banner = $showBanner")
    }

    private fun showHideWebSocketBanner(subscriptions: List<Subscription>) {
        val hasSelfHostedSubscriptions = subscriptions.count { it.baseUrl != appBaseUrl } > 0
        val usingWebSockets = repository.getConnectionProtocol() == Repository.CONNECTION_PROTOCOL_WS
        val wsRemindTimeReached = repository.getWebSocketRemindTime() < System.currentTimeMillis()
        val showBanner = hasSelfHostedSubscriptions && wsRemindTimeReached && !usingWebSockets
        val wsBanner = findViewById<View>(R.id.main_banner_websocket)
        if (showBanner) {
            wsBanner.visibility = View.VISIBLE
            if (!BuildConfig.PAYMENT_LINKS_AVAILABLE) {
                // Hide links that lead to payments, see https://github.com/binwiederhier/ntfy/issues/1463
                // This is a big fat hack, but I have to release this quickly ...
                val wsBannerMainText = findViewById<TextView>(R.id.main_banner_websocket_text)
                val raw = getString(R.string.main_banner_websocket_text)
                val unlinked = raw.replace(Regex("</?a[^>]*>"), "")
                wsBannerMainText.text = HtmlCompat.fromHtml(unlinked, HtmlCompat.FROM_HTML_MODE_LEGACY)
            }
        } else {
            wsBanner.visibility = View.GONE
        }
    }

    private fun showHideWebSocketReconnectBanner() {
        val wsReconnectBanner = findViewById<View>(R.id.main_banner_websocket_reconnect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val usingWebSockets = repository.getConnectionProtocol() == Repository.CONNECTION_PROTOCOL_WS
            val wsReconnectRemindTimeReached = repository.getWebSocketReconnectRemindTime() < System.currentTimeMillis()
            val canScheduleExactAlarms = (getSystemService(ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
            val showBanner = wsReconnectRemindTimeReached && usingWebSockets && !canScheduleExactAlarms
            Log.d(TAG, "wsReconnectRemindTimeReached: ${wsReconnectRemindTimeReached}, usingWebSockets: ${usingWebSockets}, canScheduleExactAlarms: ${canScheduleExactAlarms}")
            wsReconnectBanner.visibility = if (showBanner) View.VISIBLE else View.GONE
        } else {
            wsReconnectBanner.visibility = View.GONE
        }
    }

    private fun showHideNoNetworkBanner() {
        val banner = findViewById<View>(R.id.main_banner_no_network)
        banner.visibility = if (isNetworkAvailable(this)) View.GONE else View.VISIBLE
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            val connectivityManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            networkCallback?.let { connectivityManager.unregisterNetworkCallback(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister network callback: ${e.message}", e)
        }
        networkCallback = null
    }

    private fun schedulePeriodicPollWorker() {
        val workerVersion = repository.getPollWorkerVersion()
        val workPolicy = if (workerVersion == PollWorker.VERSION) {
            Log.d(TAG, "Poll worker version matches: choosing KEEP as existing work policy")
            ExistingPeriodicWorkPolicy.KEEP
        } else {
            Log.d(TAG, "Poll worker version DOES NOT MATCH: choosing REPLACE as existing work policy")
            repository.setPollWorkerVersion(PollWorker.VERSION)
            ExistingPeriodicWorkPolicy.REPLACE
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val work = PeriodicWorkRequestBuilder<PollWorker>(POLL_WORKER_INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .addTag(PollWorker.TAG)
            .addTag(PollWorker.WORK_NAME_PERIODIC_ALL)
            .build()
        Log.d(TAG, "Poll worker: Scheduling period work every $POLL_WORKER_INTERVAL_MINUTES minutes")
        workManager!!.enqueueUniquePeriodicWork(PollWorker.WORK_NAME_PERIODIC_ALL, workPolicy, work)
    }

    private fun schedulePeriodicDeleteWorker() {
        val workerVersion = repository.getDeleteWorkerVersion()
        val workPolicy = if (workerVersion == DeleteWorker.VERSION) {
            Log.d(TAG, "Delete worker version matches: choosing KEEP as existing work policy")
            ExistingPeriodicWorkPolicy.KEEP
        } else {
            Log.d(TAG, "Delete worker version DOES NOT MATCH: choosing REPLACE as existing work policy")
            repository.setDeleteWorkerVersion(DeleteWorker.VERSION)
            ExistingPeriodicWorkPolicy.REPLACE
        }
        val work = PeriodicWorkRequestBuilder<DeleteWorker>(DELETE_WORKER_INTERVAL_MINUTES, TimeUnit.MINUTES)
            .addTag(DeleteWorker.TAG)
            .addTag(DeleteWorker.WORK_NAME_PERIODIC_ALL)
            .build()
        Log.d(TAG, "Delete worker: Scheduling period work every $DELETE_WORKER_INTERVAL_MINUTES minutes")
        workManager!!.enqueueUniquePeriodicWork(DeleteWorker.WORK_NAME_PERIODIC_ALL, workPolicy, work)
    }

    private fun schedulePeriodicServiceRestartWorker() {
        val workerVersion = repository.getAutoRestartWorkerVersion()
        val workPolicy = if (workerVersion == SubscriberService.SERVICE_START_WORKER_VERSION) {
            Log.d(TAG, "ServiceStartWorker version matches: choosing KEEP as existing work policy")
            ExistingPeriodicWorkPolicy.KEEP
        } else {
            Log.d(TAG, "ServiceStartWorker version DOES NOT MATCH: choosing REPLACE as existing work policy")
            repository.setAutoRestartWorkerVersion(SubscriberService.SERVICE_START_WORKER_VERSION)
            ExistingPeriodicWorkPolicy.REPLACE
        }
        val work = PeriodicWorkRequestBuilder<SubscriberServiceManager.ServiceStartWorker>(SERVICE_START_WORKER_INTERVAL_MINUTES, TimeUnit.MINUTES)
            .addTag(SubscriberService.TAG)
            .addTag(SubscriberService.SERVICE_START_WORKER_WORK_NAME_PERIODIC)
            .build()
        Log.d(TAG, "ServiceStartWorker: Scheduling period work every $SERVICE_START_WORKER_INTERVAL_MINUTES minutes")
        workManager?.enqueueUniquePeriodicWork(SubscriberService.SERVICE_START_WORKER_WORK_NAME_PERIODIC, workPolicy, work)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main_action_bar, menu)
        this.menu = menu
        
        // Tint menu icons based on theme
        val toolbarTextColor = Colors.toolbarTextColor(this, repository.getDynamicColorsEnabled(), isDarkThemeOn(this))
        for (i in 0 until menu.size) {
            menu[i].icon?.setTint(toolbarTextColor)
        }
        
        showHideNotificationMenuItems()
        showHideConnectionErrorMenuItem(repository.getConnectionDetails())
        updateStatusChip()

        checkSubscriptionsMuted() // This is done here, because then we know that we've initialized the menu
        return true
    }

    private fun checkSubscriptionsMuted(delayMillis: Long = 0L) {
        lifecycleScope.launch(Dispatchers.IO) {
            delay(delayMillis) // Just to be sure we've initialized all the things, we wait a bit ...
            Log.d(TAG, "Checking global and subscription-specific 'muted until' timestamp")

            // Check global
            val changed = repository.checkGlobalMutedUntil()
            if (changed) {
                Log.d(TAG, "Global muted until timestamp expired; updating prefs")
                showHideNotificationMenuItems()
            }

            // Check subscriptions
            repository.getSubscriptions().forEach { subscription ->
                val mutedUntilExpired = subscription.mutedUntil > 1L && System.currentTimeMillis()/1000 > subscription.mutedUntil
                if (mutedUntilExpired) {
                    Log.d(TAG, "Subscription ${subscription.id}: Muted until timestamp expired, updating subscription")
                    val newSubscription = subscription.copy(mutedUntil = 0L)
                    repository.updateSubscription(newSubscription)
                }
            }
        }
    }

    private fun showHideNotificationMenuItems() {
        val mutedUntilSeconds = repository.getGlobalMutedUntil()
        runOnUiThread {
            updateBellButton(mutedUntilSeconds)

            if (!this::menu.isInitialized) {
                return@runOnUiThread
            }
            // Show/hide menu items based on build config
            val rateAppItem = menu.findItem(R.id.main_menu_rate)
            val docsItem = menu.findItem(R.id.main_menu_docs)
            val reportBugItem = menu.findItem(R.id.main_menu_report_bug)
            rateAppItem?.isVisible = BuildConfig.RATE_APP_AVAILABLE
            docsItem?.isVisible = BuildConfig.PAYMENT_LINKS_AVAILABLE // Google Payments Policy, see https://github.com/binwiederhier/ntfy/issues/1463
            reportBugItem?.isVisible = BuildConfig.PAYMENT_LINKS_AVAILABLE // Google Payments Policy, see https://github.com/binwiederhier/ntfy/issues/1463

            // Pause notification icons
            val notificationsEnabledItem = menu.findItem(R.id.main_menu_notifications_enabled)
            val notificationsDisabledUntilItem = menu.findItem(R.id.main_menu_notifications_disabled_until)
            val notificationsDisabledForeverItem = menu.findItem(R.id.main_menu_notifications_disabled_forever)
            notificationsEnabledItem?.isVisible = mutedUntilSeconds == 0L
            notificationsDisabledForeverItem?.isVisible = mutedUntilSeconds == 1L
            notificationsDisabledUntilItem?.isVisible = mutedUntilSeconds > 1L
            if (mutedUntilSeconds > 1L) {
                val formattedDate = formatDateShort(mutedUntilSeconds)
                notificationsDisabledUntilItem?.title = getString(R.string.main_menu_notifications_disabled_until, formattedDate)
            }
        }
    }

    private fun updateBellButton(mutedUntilSeconds: Long) {
        if (!this::statusBell.isInitialized) {
            return
        }
        statusBell.contentDescription = getString(if (mutedUntilSeconds == 0L)
            R.string.home_mute_global else R.string.home_unmute_global)
        statusBell.tooltipText = statusBell.contentDescription
        statusBell.setImageResource(
            when {
                mutedUntilSeconds == 0L -> R.drawable.ic_notifications_white_24dp
                mutedUntilSeconds == 1L -> R.drawable.ic_notifications_off_white_outline_24dp
                else -> R.drawable.ic_notifications_off_time_white_outline_24dp
            }
        )
        statusBell.imageTintList = ColorStateList.valueOf(
            if (mutedUntilSeconds == 0L) Design.textSecondary(this) else Design.warning(this)
        )
    }

    private fun showHideConnectionErrorMenuItem(details: Map<String, io.heckel.ntfy.db.ConnectionDetails>) {
        val hasErrors = details.values.any { it.hasError() }
        connectionErrorVisible = hasErrors
        if (!this::menu.isInitialized) {
            return
        }
        runOnUiThread {
            val connectionErrorItem = menu.findItem(R.id.main_menu_connection_error)
            connectionErrorItem?.isVisible = hasErrors
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.main_menu_history -> {
                startActivity(Intent(this, HistoryActivity::class.java))
                true
            }
            R.id.main_menu_subscribe -> {
                onSubscribeButtonClick()
                true
            }
            R.id.main_menu_notifications_enabled -> {
                onNotificationSettingsClick(enable = false)
                true
            }
            R.id.main_menu_notifications_disabled_forever -> {
                onNotificationSettingsClick(enable = true)
                true
            }
            R.id.main_menu_notifications_disabled_until -> {
                onNotificationSettingsClick(enable = true)
                true
            }
            R.id.main_menu_connection_error -> {
                onConnectionErrorClick()
                true
            }
            R.id.main_menu_test_alert -> {
                openUrgentPreview()
                true
            }
            R.id.main_menu_behavior -> {
                behaviorScreen.launch(Intent(this, BehaviorSettingsActivity::class.java))
                true
            }
            R.id.main_menu_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            R.id.main_menu_report_bug -> {
                startActivity(
                    Intent(Intent.ACTION_VIEW, getString(R.string.main_menu_report_bug_url).toUri())
                )
                true
            }
            R.id.main_menu_rate -> {
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri())
                    )
                } catch (_: ActivityNotFoundException) {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$packageName".toUri())
                    )
                }
                true
            }
            R.id.main_menu_clear_all -> {
                onClearAllClick()
                true
            }
            R.id.main_menu_docs -> {
                startActivity(
                    Intent(Intent.ACTION_VIEW, getString(R.string.main_menu_docs_url).toUri())
                )
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun onNotificationSettingsClick(enable: Boolean) {
        if (!enable) {
            Log.d(TAG, "Showing global notification settings dialog")
            val notificationFragment = NotificationFragment()
            notificationFragment.show(supportFragmentManager, NotificationFragment.TAG)
        } else {
            Log.d(TAG, "Re-enabling global notifications")
            onNotificationMutedUntilChanged(Repository.MUTED_UNTIL_SHOW_ALL)
        }
    }

    private fun onConnectionErrorClick() {
        Log.d(TAG, "Showing connection error dialog")
        val connectionErrorFragment = ConnectionErrorFragment.newInstance()
        connectionErrorFragment.show(supportFragmentManager, ConnectionErrorFragment.TAG)
    }

    override fun onNotificationMutedUntilChanged(mutedUntilTimestamp: Long) {
        repository.setGlobalMutedUntil(mutedUntilTimestamp)
        showHideNotificationMenuItems()
        runOnUiThread {
            when (mutedUntilTimestamp) {
                0L -> Toast.makeText(this@MainActivity, getString(R.string.notification_dialog_enabled_toast_message), Toast.LENGTH_LONG).show()
                1L -> Toast.makeText(this@MainActivity, getString(R.string.notification_dialog_muted_forever_toast_message), Toast.LENGTH_LONG).show()
                else -> {
                    val formattedDate = formatDateShort(mutedUntilTimestamp)
                    Toast.makeText(this@MainActivity, getString(R.string.notification_dialog_muted_until_toast_message, formattedDate), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun onSubscribeButtonClick() {
        val newFragment = AddFragment()
        newFragment.show(supportFragmentManager, AddFragment.TAG)
    }

    override fun onSubscribe(topic: String, baseUrl: String, instant: Boolean, localName: String?) {
        Log.d(TAG, "Adding subscription ${topicShortUrl(baseUrl, topic)} (instant = $instant)")

        // Add subscription to database
        val subscription = Subscription(
            id = randomSubscriptionId(),
            baseUrl = baseUrl,
            topic = topic,
            instant = instant,
            dedicatedChannels = false,
            mutedUntil = 0,
            minPriority = Repository.MIN_PRIORITY_USE_GLOBAL,
            autoDelete = Repository.AUTO_DELETE_USE_GLOBAL,
            insistent = Repository.INSISTENT_MAX_PRIORITY_USE_GLOBAL,
            lastNotificationId = null,
            icon = null,
            upAppId = null,
            upConnectorToken = null,
            displayName = localName,
            accentColor = null,
            autoClearOverride = AUTO_CLEAR_USE_GLOBAL,
            alertModeOverride = ALERT_MODE_USE_GLOBAL,
            totalCount = 0,
            newCount = 0,
            lastActive = Date().time/1000
        )
        viewModel.add(subscription)

        // Subscribe to Firebase topic if ntfy.sh (even if instant, just to be sure!)
        if (baseUrl == appBaseUrl) {
            Log.d(TAG, "Subscribing to Firebase topic $topic")
            messenger.subscribe(topic)
        }

        // Fetch cached messages
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val notifications = poller.poll(subscription)
                notifications.forEach { notification ->
                    if (notification.icon != null) {
                        DownloadManager.enqueue(this@MainActivity, notification.id, userAction = false, DownloadType.ICON)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to fetch notifications: ${e.message}", e)
            }
        }

        // Switch to detail view after adding it
        onSubscriptionItemClick(subscription)
    }

    private fun onSubscriptionItemClick(subscription: Subscription) {
        if (subscription.upAppId != null) { // UnifiedPush
            startDetailSettingsView(subscription)
        } else {
            startDetailView(subscription)
        }
    }

    private fun openChannelScreen(subscriptionId: Long) {
        val subscription = subscriptions.firstOrNull { it.id == subscriptionId } ?: return
        startDetailView(subscription)
    }

    private fun openTakeover(notification: Notification) {
        startActivity(
            Intent(this, FullScreenAlertActivity::class.java)
                .putExtra(FullScreenAlertActivity.EXTRA_FROM_INBOX, true)
                .putExtra(NotificationService.EXTRA_NOTIFICATION_ID, notification.id)
        )
    }

    private fun openUrgentPreview() {
        startActivity(Intent(this, FullScreenAlertActivity::class.java).putExtra(EXTRA_TEST, true))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_IMPORTANT, importantOnly)
        channelId?.let { outState.putLong(STATE_CHANNEL, it) }
        super.onSaveInstanceState(outState)
    }

    private fun selectDestination(important: Boolean) {
        importantOnly = important
        updateBottomNav()
        renderActiveFeed()
        findViewById<View>(R.id.home_scroll).scrollTo(0, 0)
    }

    private fun showChannelFilter() {
        val search = EditText(this).apply {
            setHint(R.string.home_channel_search)
            setSingleLine(true)
            minHeight = Design.dp(context, 48)
            background = HomeShapes.searchFieldBackground(context)
            setTextColor(Design.textPrimary(context))
            setHintTextColor(Design.textMetadata(context))
            textSize = 15f
            val inset = Design.dp(context, 16)
            setPadding(inset, 0, inset, 0)
        }
        val list = ListView(this).apply { choiceMode = android.widget.AbsListView.CHOICE_MODE_SINGLE }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = Design.dp(context, 16)
            setPadding(padding, padding, padding, 0)
            addView(search)
            addView(list)
        }
        val dialog = MaterialAlertDialogBuilder(this).setView(container)
            .setNegativeButton(android.R.string.cancel, null).create()
        fun filter(query: String) {
            val rows = listOf<Subscription?>(null) + subscriptions.filter {
                displayName(appBaseUrl, it).contains(query, true) || it.topic.contains(query, true)
            }
            val labels: List<CharSequence> = rows.map { sub ->
                if (sub == null) getString(R.string.home_all_channels) else {
                    val name = displayName(appBaseUrl, sub)
                    if (sub.displayName.isNullOrBlank()) name else android.text.SpannableStringBuilder(name).apply {
                        append('\n')
                        val start = length
                        append(topicShortUrl(sub.baseUrl, sub.topic))
                        setSpan(android.text.style.RelativeSizeSpan(0.86f), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(android.text.style.ForegroundColorSpan(Design.textMetadata(this@MainActivity)),
                            start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            list.adapter = ArrayAdapter(this, R.layout.item_channel_filter, labels)
            val selected = rows.indexOfFirst { it?.id == channelId }
            if (selected >= 0) list.setItemChecked(selected, true)
            list.setOnItemClickListener { _, _, index, _ ->
                channelId = rows[index]?.id
                dialog.dismiss()
                renderActiveFeed()
            }
        }
        search.doAfterTextChanged { filter(it.toString().trim()) }
        filter("")
        dialog.show()
    }

    private fun updateBottomNav() {
        if (!this::navInbox.isInitialized) {
            return
        }
        navInbox.isSelected = !importantOnly
        navUrgent.isSelected = importantOnly
        applyNavItem(
            R.id.home_nav_inbox_pill, R.id.home_nav_inbox_icon, R.id.home_nav_inbox_label,
            !importantOnly
        )
        applyNavItem(
            R.id.home_nav_urgent_pill, R.id.home_nav_urgent_icon, R.id.home_nav_urgent_label,
            importantOnly
        )
        applyNavItem(
            R.id.home_nav_behavior_pill, R.id.home_nav_behavior_icon, R.id.home_nav_behavior_label,
            false
        )
    }

    private fun applyNavItem(pillId: Int, iconId: Int, labelId: Int, active: Boolean) {
        val color = if (active) Design.accentBright(this) else Design.textSecondary(this)
        findViewById<View>(pillId).background = if (active) HomeShapes.navPillBackground(this) else null
        findViewById<ImageView>(iconId).imageTintList = ColorStateList.valueOf(color)
        findViewById<TextView>(labelId).setTextColor(color)
    }

    private fun renderActiveFeed() {
        if (!this::feedAdapter.isInitialized) return
        val byId = subscriptions.associateBy { it.id }
        val names = subscriptions.associate { it.id to displayName(appBaseUrl, it) }
        val compact = repository.getCardDensity() == Repository.CARD_DENSITY_COMPACT
        val timeFormat = repository.getTimeFormat()
        fun item(n: Notification): HomeFeedItem {
            val sub = byId[n.subscriptionId]
            return HomeFeedItem(n, names[n.subscriptionId].orEmpty(), sub?.topic.orEmpty(), sub?.accentColor, compact, timeFormat)
        }
        val now = System.currentTimeMillis() / 1000
        val query = searchQuery
        val filtered = activeNotifications.asSequence()
            .filter { it.snoozedUntil <= now && (!importantOnly || it.priority >= PRIORITY_HIGH) }
            .filter { channelId == null || it.subscriptionId == channelId }
            .filter { matchesQuery(it, names[it.subscriptionId].orEmpty(), query) ||
                byId[it.subscriptionId]?.topic?.contains(query.removePrefix("#"), ignoreCase = true) == true }
            .sortedByDescending { it.timestamp }.toList()
        scopeLabel.text = if (importantOnly) getString(R.string.home_scope_important, filtered.size)
            else getString(R.string.home_scope_count, getString(R.string.home_tab_all), filtered.size)
        channelFilter.text = channelId?.let { names[it] } ?: getString(R.string.home_all_channels)
        channelFilter.contentDescription = getString(R.string.home_filter_by, channelFilter.text)
        channelFilter.isSelected = channelId != null
        findViewById<View>(R.id.home_filter_actions).isVisible = channelId != null
        findViewById<View>(R.id.home_open_channel).isVisible = channelId != null

        val pinned = filtered.firstOrNull { it.priority >= PRIORITY_MAX }
        pinnedNotification = pinned
        pinnedCard.isVisible = pinned != null
        if (pinned != null) {
            pinnedViews.bind(item(pinned), pinned = true)
        }

        val remaining = if (pinned != null) filtered.filter { it.id != pinned.id } else filtered
        val groups = mutableListOf<HomeGroup>()
        var currentLabel: String? = null
        var currentItems = mutableListOf<HomeFeedItem>()
        remaining.forEach { notification ->
            val label = Design.dayLabel(this, notification.timestamp)
            if (label != currentLabel) {
                if (currentLabel != null) {
                    groups.add(HomeGroup(currentLabel!!, currentItems, pinned != null && groups.isEmpty()))
                }
                currentLabel = label
                currentItems = mutableListOf()
            }
            currentItems.add(item(notification))
        }
        if (currentLabel != null) {
            groups.add(HomeGroup(currentLabel!!, currentItems, pinned != null && groups.isEmpty()))
        }
        feedAdapter.submitList(groups)

        val isEmpty = groups.isEmpty() && pinned == null
        groupsList.isVisible = groups.isNotEmpty()
        emptyView.isVisible = isEmpty
        footer.isVisible = !isEmpty
        if (isEmpty) {
            // Three distinct empty states: search, channel tab, empty inbox
            val (titleRes, subtitleRes) = when {
                query.isNotEmpty() -> R.string.home_empty_search_title to R.string.home_empty_search_subtitle
                importantOnly -> R.string.home_empty_important_title to R.string.home_empty_important_subtitle
                channelId != null ->
                    R.string.home_empty_channel_title to R.string.home_empty_channel_subtitle
                else -> R.string.home_empty_title to R.string.home_empty_subtitle
            }
            emptyTitle.setText(titleRes)
            emptySubtitle.setText(subtitleRes)
            emptySubtitle.isVisible = true
        }

    }

    private fun matchesQuery(notification: Notification, channelName: String, query: String): Boolean {
        if (query.isEmpty()) {
            return true
        }
        if (query.startsWith("#")) {
            val needle = query.substring(1).trim().lowercase()
            return needle.isEmpty() || channelName.lowercase().contains(needle)
        }
        val needle = query.lowercase()
        return channelName.lowercase().contains(needle) || notification.title.lowercase().contains(needle)
            || decodeMessage(notification).lowercase().contains(needle)
            || splitTags(notification.tags).any { it.lowercase().contains(needle) }
    }

    private fun updateStatusChip() {
        if (!this::statusDot.isInitialized) {
            return
        }
        val instantBaseUrls = subscriptions.filter { it.instant }.map { it.baseUrl }.distinct()
        val (labelRes, colorRes) = when {
            instantBaseUrls.isEmpty() -> R.string.home_status_polling to R.color.exec_text_metadata
            instantBaseUrls.any { connectionDetails[it]?.hasError() == true } -> R.string.home_status_offline to R.color.exec_priority_urgent
            instantBaseUrls.all { connectionDetails[it]?.state == ConnectionState.CONNECTED } -> R.string.home_status_live to R.color.exec_accent_bright
            else -> R.string.home_status_connecting to R.color.exec_warning
        }
        statusLabel.setText(labelRes)
        statusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, colorRes))
    }

    private fun onAcknowledgeClick(notification: Notification) {
        lifecycleScope.launch(Dispatchers.IO) {
            InboxActions.acknowledge(applicationContext, repository, notification)
            withContext(Dispatchers.Main) { offerRestore(notification.id) }
        }
    }

    private fun offerRestore(id: String) {
        showUndoSnackbar(getString(R.string.exec_acknowledged_toast)) {
            lifecycleScope.launch(Dispatchers.IO) { repository.restoreNotificationToActive(id) }
        }
    }

    private fun onAcknowledgeAllClick(restoreIds: List<String>) {
        lifecycleScope.launch(Dispatchers.IO) {
            InboxActions.acknowledgeAll(applicationContext, repository, null)
            withContext(Dispatchers.Main) {
                showUndoSnackbar(getString(R.string.home_cleared_snackbar)) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        restoreIds.forEach { repository.restoreNotificationToActive(it) }
                    }
                }
            }
        }
    }

    /** 5s snackbar with an undo action, anchored above the bottom navigation. */
    private fun showUndoSnackbar(message: String, onUndo: () -> Unit) {
        if (isFinishing || isDestroyed) {
            return
        }
        val snackbar = Snackbar.make(findViewById(R.id.home_root), message, Snackbar.LENGTH_LONG)
        snackbar.duration = UNDO_SNACKBAR_MILLIS
        snackbar.setAnchorView(bottomNav)
        snackbar.setBackgroundTint(Design.surfaceHighest(this))
        snackbar.setTextColor(Design.textPrimary(this))
        snackbar.setActionTextColor(Design.accentBright(this))
        snackbar.setAction(R.string.home_undo) { onUndo() }
        snackbar.show()
    }

    /** Overflow menu of the Home header: the same items as the (hidden) toolbar menu. */
    private fun showHomeOverflowMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_main_action_bar, popup.menu)
        val popupMenu = popup.menu
        // The header bell button carries the notification status instead of these three items
        popupMenu.removeItem(R.id.main_menu_notifications_enabled)
        popupMenu.removeItem(R.id.main_menu_notifications_disabled_until)
        popupMenu.removeItem(R.id.main_menu_notifications_disabled_forever)
        popupMenu.findItem(R.id.main_menu_connection_error)?.isVisible = connectionErrorVisible
        popupMenu.findItem(R.id.main_menu_rate)?.isVisible = BuildConfig.RATE_APP_AVAILABLE
        popupMenu.findItem(R.id.main_menu_docs)?.isVisible = BuildConfig.PAYMENT_LINKS_AVAILABLE
        popupMenu.findItem(R.id.main_menu_report_bug)?.isVisible = BuildConfig.PAYMENT_LINKS_AVAILABLE
        popup.setOnMenuItemClickListener { item -> onOptionsItemSelected(item) }
        popup.show()
    }

    private fun onClearAllClick() {
        val now = System.currentTimeMillis() / 1000
        val restoreIds = activeNotifications
            .filter { it.snoozedUntil <= now }
            .map { it.id }
        if (restoreIds.isEmpty()) {
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.home_clear_all_confirm_title)
            .setMessage(
                resources.getQuantityString(
                    R.plurals.home_clear_all_confirm_message,
                    restoreIds.size,
                    restoreIds.size
                )
            )
            .setNegativeButton(R.string.home_clear_all_confirm_cancel, null)
            .setPositiveButton(R.string.home_clear_all_confirm_ok) { _, _ -> onAcknowledgeAllClick(restoreIds) }
            .show()
    }

    private fun refreshAllSubscriptions() {
        lifecycleScope.launch(Dispatchers.IO) {
            Log.d(TAG, "Polling for new notifications")
            var errors = 0
            var errorMessage = "" // First error
            var newNotificationsCount = 0
            repository.getSubscriptions().forEach { subscription ->
                Log.d(TAG, "Polling subscription: $subscription")
                try {
                    val newNotifications = poller.poll(subscription)
                    newNotificationsCount += newNotifications.size
                    newNotifications.forEach { notification ->
                        dispatcher?.dispatch(subscription, notification)
                    }
                } catch (e: Exception) {
                    val topic = displayName(appBaseUrl, subscription)
                    if (errorMessage == "") errorMessage = "$topic: ${e.message}"
                    errors++
                }
            }
            val toastMessage = if (errors > 0) {
                getString(R.string.refresh_message_error, errors, errorMessage)
            } else if (newNotificationsCount == 0) {
                getString(R.string.refresh_message_no_results)
            } else {
                getString(R.string.refresh_message_result, newNotificationsCount)
            }
            runOnUiThread {
                Toast.makeText(this@MainActivity, toastMessage, Toast.LENGTH_LONG).show()
                mainListContainer.isRefreshing = false
            }
            Log.d(TAG, "Finished polling for new notifications")
        }
    }

    private fun startDetailView(subscription: Subscription, openHistory: Boolean = false) {
        Log.d(TAG, "Entering detail view for subscription $subscription")

        val intent = Intent(this, DetailActivity::class.java)
        intent.putExtra(EXTRA_SUBSCRIPTION_ID, subscription.id)
        intent.putExtra(EXTRA_SUBSCRIPTION_BASE_URL, subscription.baseUrl)
        intent.putExtra(EXTRA_SUBSCRIPTION_TOPIC, subscription.topic)
        intent.putExtra(EXTRA_SUBSCRIPTION_DISPLAY_NAME, displayName(appBaseUrl, subscription))
        intent.putExtra(EXTRA_SUBSCRIPTION_INSTANT, subscription.instant)
        intent.putExtra(EXTRA_SUBSCRIPTION_MUTED_UNTIL, subscription.mutedUntil)
        if (openHistory) {
            intent.putExtra(DetailActivity.EXTRA_OPEN_HISTORY, true)
        }
        startActivity(intent)
    }

    private fun startDetailSettingsView(subscription: Subscription) {
        Log.d(TAG, "Opening subscription settings for ${topicShortUrl(subscription.baseUrl, subscription.topic)}")

        val intent = Intent(this, DetailSettingsActivity::class.java)
        intent.putExtra(DetailActivity.EXTRA_SUBSCRIPTION_ID, subscription.id)
        intent.putExtra(DetailActivity.EXTRA_SUBSCRIPTION_BASE_URL, subscription.baseUrl)
        intent.putExtra(DetailActivity.EXTRA_SUBSCRIPTION_TOPIC, subscription.topic)
        intent.putExtra(DetailActivity.EXTRA_SUBSCRIPTION_DISPLAY_NAME, displayName(appBaseUrl, subscription))
        startActivity(intent)
    }

    // FIXME 2026-05-04: Remove this migration after 1 month
    private fun migrateSubscriptionIconsFromCache() {
        lifecycleScope.launch(Dispatchers.IO) {
            delay(5_000) // 5 seconds
            try {
                val oldDir = File(cacheDir, SUBSCRIPTION_ICONS)
                if (!oldDir.exists() || !oldDir.isDirectory) return@launch
                val newDir = File(filesDir, SUBSCRIPTION_ICONS)
                if (!newDir.exists()) newDir.mkdirs()
                oldDir.listFiles()?.forEach { oldFile ->
                    val newFile = File(newDir, oldFile.name)
                    if (newFile.exists()) {
                        oldFile.delete()
                        return@forEach
                    }
                    if (oldFile.renameTo(newFile)) {
                        val subscriptionId = oldFile.name.toLongOrNull() ?: return@forEach
                        val newUri = FileProvider.getUriForFile(
                            this@MainActivity,
                            BuildConfig.APPLICATION_ID + ".provider",
                            newFile
                        )
                        repository.updateSubscriptionIcon(subscriptionId, newUri.toString())
                    }
                }
                oldDir.delete()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to migrate subscription icons", e)
            }
        }
    }

    companion object {
        const val TAG = "NtfyMainActivity"
        const val EXTRA_SUBSCRIPTION_ID = "subscriptionId"
        const val EXTRA_SUBSCRIPTION_BASE_URL = "subscriptionBaseUrl"
        const val EXTRA_SUBSCRIPTION_TOPIC = "subscriptionTopic"
        const val EXTRA_SUBSCRIPTION_DISPLAY_NAME = "subscriptionDisplayName"
        const val EXTRA_SUBSCRIPTION_INSTANT = "subscriptionInstant"
        const val EXTRA_SUBSCRIPTION_MUTED_UNTIL = "subscriptionMutedUntil"

        // Preview mode of the urgent takeover; FullScreenAlertActivity has to read the same value
        const val EXTRA_TEST = "io.heckel.ntfy.EXTRA_TEST"
        const val ANIMATION_DURATION = 80L
        const val ONE_DAY_MILLIS = 86400000L

        private const val STATE_IMPORTANT = "importantOnly"
        private const val STATE_CHANNEL = "channelId"
        const val PENDING_ALERT_RECOVERY = "pendingAlertRecovery"
        const val PRIVATE_STATE_FILE = "main_activity_state"

        // Undo window of the acknowledge / clear-all snackbars
        private const val UNDO_SNACKBAR_MILLIS = 5000

        // As per documentation: The minimum repeat interval that can be defined is 15 minutes
        // (same as the JobScheduler API), but in practice 15 doesn't work. Using 16 here.
        // Thanks to varunon9 (https://gist.github.com/varunon9/f2beec0a743c96708eb0ef971a9ff9cd) for this!

        const val POLL_WORKER_INTERVAL_MINUTES = 60L
        const val DELETE_WORKER_INTERVAL_MINUTES = 8 * 60L
        const val SERVICE_START_WORKER_INTERVAL_MINUTES = 3 * 60L
    }
}
