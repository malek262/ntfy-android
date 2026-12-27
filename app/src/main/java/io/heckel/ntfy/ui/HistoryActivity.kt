package io.heckel.ntfy.ui

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.view.WindowCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.switchMap
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import io.heckel.ntfy.R
import io.heckel.ntfy.db.Notification
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.db.Subscription
import io.heckel.ntfy.util.displayName

class HistoryActivity : AppCompatActivity() {
    private val repository by lazy { Repository.getInstance(this) }
    private val request = MutableLiveData("" to PAGE_SIZE)
    private var channels = emptyMap<Long, Subscription>()
    private var results = emptyList<Notification>()
    private val adapter = HomeRowAdapter(::openReader, ::openReader)

    private fun openReader(notification: Notification) {
        MessageReaderSheet.show(supportFragmentManager, notification.id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        window.statusBarColor = Design.background(this)
        window.navigationBarColor = Design.background(this)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        findViewById<MaterialToolbar>(R.id.history_toolbar).setNavigationOnClickListener { finish() }
        val list = findViewById<RecyclerView>(R.id.history_list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        val search = findViewById<EditText>(R.id.history_search)
        search.background = HomeShapes.searchFieldBackground(this)
        val clear = findViewById<View>(R.id.history_clear)
        clear.setOnClickListener { search.text.clear() }
        search.doAfterTextChanged {
            clear.isVisible = !it.isNullOrEmpty()
            request.value = it.toString().trim() to PAGE_SIZE
            list.scrollToPosition(0)
        }
        val more = findViewById<View>(R.id.history_more)
        more.setOnClickListener {
            val (query, limit) = request.value ?: return@setOnClickListener
            request.value = query to limit + PAGE_SIZE
        }
        repository.getSubscriptionsLiveData().observe(this) {
            channels = it.associateBy(Subscription::id)
            render()
        }
        request.switchMap { (query, limit) -> repository.getHistoryFeed(query, limit + 1) }.observe(this) {
            val (query, limit) = request.value ?: return@observe
            results = it.take(limit)
            more.isVisible = it.size > limit
            findViewById<TextView>(R.id.history_empty).apply {
                isVisible = it.isEmpty()
                setText(if (query.isBlank()) R.string.channel_history_empty_title else R.string.home_empty_search_title)
            }
            render()
        }
    }

    private fun render() {
        val baseUrl = getString(R.string.app_base_url)
        adapter.submitList(results.mapNotNull { notification ->
            val channel = channels[notification.subscriptionId] ?: return@mapNotNull null
            HomeFeedItem(notification, displayName(baseUrl, channel), channel.topic, channel.accentColor,
                repository.getCardDensity() == Repository.CARD_DENSITY_COMPACT, repository.getTimeFormat())
        })
    }

    private companion object { const val PAGE_SIZE = 50 }
}
