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
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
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
import androidx.core.widget.NestedScrollView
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
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import androidx.constraintlayout.widget.ConstraintLayout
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
import io.heckel.ntfy.util.MessagePreview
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
    private lateinit var tabsList: RecyclerView
    private lateinit var groupsList: RecyclerView
    private lateinit var tabAdapter: HomeTabAdapter
    private lateinit var feedAdapter: HomeFeedAdapter
    private var cardPrefsSignature = 0
    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var statusBell: ImageView
    private lateinit var searchInput: EditText
    private lateinit var searchClear: View
    private lateinit var pinnedCard: View
    private lateinit var pinnedPriority: TextView
    private lateinit var pinnedMeta: TextView
    private lateinit var pinnedTimestamp: TextView
    private lateinit var pinnedTitle: TextView
    private lateinit var pinnedBody: TextView
    private lateinit var pinnedUnreadDot: View
    private lateinit var emptyView: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptySubtitle: TextView
    private lateinit var footer: View
    private lateinit var fab: MaterialButton
    private lateinit var bottomNav: View
    private lateinit var navInbox: View
    private lateinit var navUrgent: View
    private lateinit var navBehavior: View
    private lateinit var homeScroll: NestedScrollView
    private lateinit var homeContent: View
    private lateinit var overflowButton: View
    private lateinit var fixedTabs: ViewGroup
    private lateinit var fixedTabAll: View
    private lateinit var fixedTabImportant: View
    private lateinit var tabsFade: View
    private lateinit var tabsChevron: View

    // Inbox state
    private var currentFilter: HomeFilter = HomeFilter.All
    private var searchQuery: String = ""
    private var pinnedNotification: Notification? = null
    private var fabExpanded = true
    private var connectionErrorVisible = false

    /** Bottom navigation follows the destination, not the selected tab. */
    private enum class NavDestination { INBOX, URGENT, BEHAVIOR }
    private var navDestination = NavDestination.INBOX
    private var lastHomeDestination = NavDestination.INBOX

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

        // Header: logo tile, status pill (connection + notification status), SOS and overflow
        findViewById<View>(R.id.home_logo).background = HomeShapes.rounded(
            this,
            12,
            ContextCompat.getColor(this, R.color.exec_accent_tint)
        )
        findViewById<View>(R.id.home_status_pill).apply {
            background = HomeShapes.statusPillBackground(this@MainActivity)
            setOnClickListener {
                onNotificationSettingsClick(enable = repository.getGlobalMutedUntil() != 0L)
            }
        }
        statusDot = findViewById(R.id.home_status_dot)
        statusDot.background = HomeShapes.dot()
        statusLabel = findViewById(R.id.home_status_label)
        statusBell = findViewById(R.id.home_status_bell)
        findViewById<View>(R.id.home_sos).apply {
            background = HomeShapes.tonalDangerBackground(this@MainActivity)
            setOnClickListener { openUrgentPreview() }
        }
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

        // Channel tabs: "All" and "Important" are pinned, only the channel tabs scroll
        tabsList = findViewById(R.id.home_tabs_list)
        tabsList.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        tabsList.isNestedScrollingEnabled = false
        tabAdapter = HomeTabAdapter { tab -> onTabClick(tab) }
        tabsList.adapter = tabAdapter
        fixedTabs = findViewById(R.id.home_tabs_fixed)
        fixedTabAll = LayoutInflater.from(this).inflate(R.layout.item_home_tab, fixedTabs, false)
        fixedTabImportant = LayoutInflater.from(this).inflate(R.layout.item_home_tab, fixedTabs, false)
        fixedTabs.addView(fixedTabAll)
        fixedTabs.addView(fixedTabImportant)
        tabsFade = findViewById(R.id.home_tabs_fade)
        tabsChevron = findViewById(R.id.home_tabs_chevron)

        // Pinned urgent card
        pinnedCard = findViewById(R.id.home_pinned_card)
        pinnedCard.background = HomeShapes.pinnedCardBackground(this)
        pinnedCard.foreground = HomeShapes.ripple(this, 12)
        findViewById<View>(R.id.home_pinned_icon_background).apply {
            background = HomeShapes.dot()
            backgroundTintList = ColorStateList.valueOf(Design.surfaceHighest(this@MainActivity))
        }
        pinnedUnreadDot = findViewById(R.id.home_pinned_dot)
        pinnedUnreadDot.background = HomeShapes.dot()
        pinnedPriority = findViewById(R.id.home_pinned_priority)
        pinnedMeta = findViewById(R.id.home_pinned_meta)
        pinnedTimestamp = findViewById(R.id.home_pinned_timestamp)
        pinnedTitle = findViewById(R.id.home_pinned_title)
        pinnedBody = findViewById(R.id.home_pinned_body)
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

        // Extended FAB ("Subscribe")
        fab = findViewById(R.id.fab)
        fab.setOnClickListener {
            onSubscribeButtonClick()
        }
        setFabExpanded(true)
        fab.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            applyHomeInsets()
        }

        // The last row has to stay readable and tappable above the bottom nav and the FAB
        homeScroll = findViewById(R.id.home_scroll)
        homeContent = findViewById(R.id.home_content)
        homeScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            setFabExpanded(scrollY <= Design.dp(this, 8))
        }

        // Bottom navigation
        bottomNav = findViewById(R.id.home_bottom_nav)
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(bottom = systemBars.bottom)
            insets
        }
        bottomNav.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            applyHomeInsets()
        }
        applyHomeInsets()
        navInbox = findViewById(R.id.home_nav_inbox)
        navUrgent = findViewById(R.id.home_nav_urgent)
        navBehavior = findViewById(R.id.home_nav_behavior)
        navInbox.setOnClickListener {
            navDestination = NavDestination.INBOX
            lastHomeDestination = NavDestination.INBOX
            selectFilter(HomeFilter.All)
        }
        navUrgent.setOnClickListener {
            navDestination = NavDestination.URGENT
            lastHomeDestination = NavDestination.URGENT
            selectFilter(HomeFilter.Important)
        }
        navBehavior.setOnClickListener {
            navDestination = NavDestination.BEHAVIOR
            updateBottomNav()
            startActivity(Intent(this, BehaviorSettingsActivity::class.java))
        }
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
                renderTabs()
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
        // Coming back from the Behavior screen restores the previous Home destination
        if (navDestination == NavDestination.BEHAVIOR) {
            navDestination = lastHomeDestination
        }
        updateBottomNav()
        showHideNotificationMenuItems()
        connectionDetails = repository.getConnectionDetails()
        showHideConnectionErrorMenuItem(connectionDetails)
        showHideNoNetworkBanner()
        renderActiveFeed() // Density/quick action preferences may have changed in settings
        updateStatusChip()
        // Rebind the cards when density, quick action or time format preferences changed in settings
        val signature = listOf(repository.getCardDensity(), repository.getCardQuickActions(), repository.getTimeFormat()).hashCode()
        if (signature != cardPrefsSignature) {
            cardPrefsSignature = signature
            if (this::feedAdapter.isInitialized) {
                feedAdapter.notifyDataSetChanged()
            }
            if (this::tabAdapter.isInitialized) {
                tabAdapter.notifyDataSetChanged()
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

    /** Notification status lives on the connection pill, not in a second bell icon. */
    private fun updateBellButton(mutedUntilSeconds: Long) {
        if (!this::statusBell.isInitialized) {
            return
        }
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
            R.id.main_menu_behavior -> {
                startActivity(Intent(this, BehaviorSettingsActivity::class.java))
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

    override fun onSubscribe(topic: String, baseUrl: String, instant: Boolean) {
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
            displayName = null,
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
                .putExtra(NotificationService.EXTRA_NOTIFICATION_ID, notification.id)
        )
    }

    private fun openUrgentPreview() {
        startActivity(Intent(this, FullScreenAlertActivity::class.java).putExtra(EXTRA_TEST, true))
    }

    private fun selectFilter(filter: HomeFilter) {
        currentFilter = filter
        renderActiveFeed(scrollSelectedTabIntoView = true)
        updateBottomNav()
    }

    /**
     * A tab in the strip only changes the filter. The destination stays put, except that leaving
     * the Important filter while on the Urgent destination falls back to the inbox.
     */
    private fun onTabClick(tab: HomeTab) {
        if (navDestination == NavDestination.URGENT && tab.filter !is HomeFilter.Important) {
            navDestination = NavDestination.INBOX
            lastHomeDestination = NavDestination.INBOX
        }
        selectFilter(tab.filter)
    }

    private fun updateBottomNav() {
        if (!this::navInbox.isInitialized) {
            return
        }
        applyNavItem(
            R.id.home_nav_inbox_pill, R.id.home_nav_inbox_icon, R.id.home_nav_inbox_label,
            navDestination == NavDestination.INBOX
        )
        applyNavItem(
            R.id.home_nav_urgent_pill, R.id.home_nav_urgent_icon, R.id.home_nav_urgent_label,
            navDestination == NavDestination.URGENT
        )
        applyNavItem(
            R.id.home_nav_behavior_pill, R.id.home_nav_behavior_icon, R.id.home_nav_behavior_label,
            navDestination == NavDestination.BEHAVIOR
        )
    }

    private fun applyNavItem(pillId: Int, iconId: Int, labelId: Int, active: Boolean) {
        val color = if (active) Design.accentBright(this) else Design.textSecondary(this)
        findViewById<View>(pillId).background = if (active) HomeShapes.navPillBackground(this) else null
        findViewById<ImageView>(iconId).imageTintList = ColorStateList.valueOf(color)
        findViewById<TextView>(labelId).setTextColor(color)
    }

    private fun renderTabs(scrollSelectedIntoView: Boolean = false) {
        if (!this::tabAdapter.isInitialized) {
            return
        }
        // Snoozed notifications are hidden until they come back
        val now = System.currentTimeMillis() / 1000
        val active = activeNotifications.filter { it.snoozedUntil <= now }
        // The pinned card is excluded from every tab count, so a tab count always equals the
        // number of rows the list shows (see the day-group counts).
        val counted = active.filter { it.id != pinnedNotification?.id }
        val countsBySubscription = counted.groupingBy { it.subscriptionId }.eachCount()

        // Pinned, non-scrolling leading tabs
        HomeTabBinder.bind(
            fixedTabAll,
            HomeTab(
                HomeFilter.All,
                getString(R.string.home_tab_all),
                counted.size,
                important = false,
                selected = currentFilter is HomeFilter.All
            ),
            ::onTabClick
        )
        HomeTabBinder.bind(
            fixedTabImportant,
            HomeTab(
                HomeFilter.Important,
                getString(R.string.home_tab_important),
                counted.count { it.priority >= PRIORITY_HIGH },
                important = true,
                selected = currentFilter is HomeFilter.Important
            ),
            ::onTabClick
        )

        // Scrolling channel tabs
        val channelTabs = subscriptions.map { subscription ->
            HomeTab(
                HomeFilter.Channel(subscription.id),
                displayName(appBaseUrl, subscription),
                countsBySubscription[subscription.id] ?: 0,
                important = false,
                selected = currentFilter == HomeFilter.Channel(subscription.id)
            )
        }
        if (scrollSelectedIntoView) {
            tabAdapter.submitList(channelTabs) { scrollSelectedTabIntoView(channelTabs) }
        } else {
            tabAdapter.submitList(channelTabs)
        }

        // The fade and the chevron only make sense when there is something to scroll to
        val hasChannels = channelTabs.isNotEmpty()
        tabsFade.isVisible = hasChannels
        tabsChevron.isVisible = hasChannels
    }

    /**
     * The selected tab has to be fully readable: it is scrolled to the start edge of the strip, so
     * its label is never clipped by the trailing fade and never touches the screen edge.
     */
    private fun scrollSelectedTabIntoView(tabs: List<HomeTab>) {
        val index = tabs.indexOfFirst { it.selected }
        if (index < 0) {
            return
        }
        tabsList.post {
            (tabsList.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
                index,
                0
            )
        }
    }

    private fun renderActiveFeed(scrollSelectedTabIntoView: Boolean = false) {
        if (!this::feedAdapter.isInitialized) {
            return
        }
        val namesById = subscriptions.associate { it.id to displayName(appBaseUrl, it) }
        // Snoozed notifications are hidden until they come back
        val now = System.currentTimeMillis() / 1000
        val query = searchQuery
        val filtered = activeNotifications
            .filter { it.snoozedUntil <= now }
            .filter { matchesFilter(it) }
            .filter { matchesQuery(it, namesById[it.subscriptionId].orEmpty(), query) }
            .sortedByDescending { it.timestamp }

        val pinned = filtered.firstOrNull { it.priority >= PRIORITY_MAX }
        pinnedNotification = pinned
        pinnedCard.isVisible = pinned != null
        if (pinned != null) {
            bindPinnedCard(pinned, namesById[pinned.subscriptionId].orEmpty())
        }

        val remaining = if (pinned != null) filtered.filter { it.id != pinned.id } else filtered
        val groups = mutableListOf<HomeGroup>()
        var currentLabel: String? = null
        var currentItems = mutableListOf<HomeFeedItem>()
        remaining.forEach { notification ->
            val label = Design.dayLabel(this, notification.timestamp)
            if (label != currentLabel) {
                if (currentLabel != null) {
                    groups.add(HomeGroup(currentLabel!!, currentItems))
                }
                currentLabel = label
                currentItems = mutableListOf()
            }
            currentItems.add(HomeFeedItem(notification, namesById[notification.subscriptionId].orEmpty()))
        }
        if (currentLabel != null) {
            groups.add(HomeGroup(currentLabel!!, currentItems))
        }
        feedAdapter.submitList(groups)

        val isEmpty = groups.isEmpty() && pinned == null
        groupsList.isVisible = !isEmpty
        emptyView.isVisible = isEmpty
        footer.isVisible = !isEmpty
        if (isEmpty) {
            // Three distinct empty states: search, channel tab, empty inbox
            val (titleRes, subtitleRes) = when {
                query.isNotEmpty() -> R.string.home_empty_search_title to R.string.home_empty_search_subtitle
                currentFilter is HomeFilter.Channel ->
                    R.string.home_empty_channel_title to R.string.home_empty_channel_subtitle
                else -> R.string.home_empty_title to R.string.home_empty_subtitle
            }
            emptyTitle.setText(titleRes)
            emptySubtitle.setText(subtitleRes)
            emptySubtitle.isVisible = true
        }

        renderTabs(scrollSelectedTabIntoView)
    }

    private fun bindPinnedCard(notification: Notification, channelName: String) {
        val priority = notification.priority
        val roleColor = Design.priorityColor(this, priority)
        ChannelBadgeKit.bindPriorityBadge(pinnedPriority, priority)
        pinnedPriority.setTextColor(roleColor)
        // One casing rule for the channel name everywhere: lowercase, ellipsised
        pinnedMeta.text = HomeShapes.noBreakSlashes(channelName.lowercase())
        pinnedTimestamp.text = Design.formatTimestamp(this, notification.timestamp)
        // Same unread rule as every row: 12dp dot on the avatar's top-end corner
        val isUnread = !notification.isRead
        pinnedUnreadDot.isVisible = isUnread
        if (isUnread) {
            pinnedUnreadDot.backgroundTintList =
                ColorStateList.valueOf(Design.accentBright(this))
        }
        // Previews must never leak markdown markers
        val decoded = decodeMessage(notification)
        val cardTitle = MessagePreview.titleFor(notification.title, decoded, channelName)
        pinnedTitle.isVisible = cardTitle != null
        pinnedTitle.text = cardTitle?.let { HomeShapes.noBreakSlashes(it) }.orEmpty()
        val preview = MessagePreview.bodyFor(notification.title, decoded, channelName)
        pinnedBody.isVisible = preview.isNotEmpty()
        pinnedBody.text = HomeShapes.noBreakSlashes(preview)
    }

    private fun matchesFilter(notification: Notification): Boolean = when (val filter = currentFilter) {
        is HomeFilter.All -> true
        is HomeFilter.Important -> notification.priority >= PRIORITY_HIGH
        is HomeFilter.Channel -> notification.subscriptionId == filter.subscriptionId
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
        return notification.title.lowercase().contains(needle)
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
            withContext(Dispatchers.Main) {
                showUndoSnackbar(getString(R.string.home_acknowledged_snackbar)) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        repository.restoreNotificationToActive(notification.id)
                    }
                }
            }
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

    /**
     * Keeps the FAB 16dp above the bottom navigation and gives the scrolling content enough bottom
     * padding that the last row always scrolls clear of the FAB.
     */
    private fun applyHomeInsets() {
        if (!this::fab.isInitialized || !this::homeContent.isInitialized) {
            return
        }
        val navHeight = bottomNav.height
        if (navHeight <= 0) {
            return
        }
        val fabHeight = if (fab.height > 0) fab.height else Design.dp(this, FAB_HEIGHT_DP)
        val clearance = Design.dp(this, FAB_CLEARANCE_DP)
        (fab.layoutParams as? ConstraintLayout.LayoutParams)?.let { params ->
            val margin = navHeight + clearance
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin
                fab.layoutParams = params
            }
        }
        homeContent.updatePadding(
            bottom = navHeight + fabHeight + clearance + Design.dp(this, CONTENT_CLEARANCE_DP)
        )
    }

    /** Extended FAB at the top of the list, 56dp icon-only FAB once the list scrolls down. */
    private fun setFabExpanded(expanded: Boolean) {
        if (fabExpanded == expanded) {
            return
        }
        fabExpanded = expanded
        if (expanded) {
            fab.text = getString(R.string.home_fab_subscribe)
            fab.iconPadding = Design.dp(this, 8)
            fab.setPadding(Design.dp(this, 20), 0, Design.dp(this, 20), 0)
        } else {
            fab.text = ""
            fab.iconPadding = 0
            val side = (Design.dp(this, FAB_HEIGHT_DP) - Design.dp(this, FAB_ICON_DP)) / 2
            fab.setPadding(side, 0, side, 0)
        }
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

        // Home layout metrics (dp)
        private const val FAB_HEIGHT_DP = 56
        private const val FAB_ICON_DP = 22
        private const val FAB_CLEARANCE_DP = 16
        private const val CONTENT_CLEARANCE_DP = 24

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
