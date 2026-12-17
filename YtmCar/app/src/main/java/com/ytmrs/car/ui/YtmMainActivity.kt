package com.ytmrs.car.ui

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.ytmrs.car.api.YtmInnerTubeClient
import com.ytmrs.car.data.YtmImageCache
import com.ytmrs.car.databinding.ActivityYtmMainBinding
import com.ytmrs.car.download.YtmDownloadManager
import com.ytmrs.car.model.*
import com.ytmrs.car.player.YtmPlayerController
import com.ytmrs.car.theme.YtmFonts
import com.ytmrs.car.theme.YtmThemeManager
import com.ytmrs.car.theme.YtmThemePreset
import java.util.Locale
import java.util.concurrent.Executors

class YtmMainActivity : AppCompatActivity(), YtmPlayerController.Listener, YtmDownloadManager.Listener {

    private sealed class NavRoute {
        data class Home(val chipParams: String? = null) : NavRoute()
        object Explore : NavRoute()
        data class MoodCategory(val title: String, val params: String) : NavRoute()
        data class Search(val query: String, val filterIdx: Int = 0) : NavRoute()
        data class CollectionPage(val id: String, val isAlbum: Boolean) : NavRoute()
        data class ArtistPage(val artistId: String) : NavRoute()
        data class Library(val tabIdx: Int = 0) : NavRoute() // 0=Downloads, 1=Liked, 2=Saved, 3=History
    }

    private enum class NpTab { LYRICS, QUEUE, RELATED }
    private enum class DownloadsFilter { ALBUMS, ARTISTS, SONGS }

    private var downloadsFilter: DownloadsFilter = DownloadsFilter.ALBUMS
    private var selectedOfflineAlbumKey: String? = null
    private var selectedOfflineArtistKey: String? = null

    private lateinit var b: ActivityYtmMainBinding
    private lateinit var player: YtmPlayerController
    private lateinit var themeManager: YtmThemeManager

    private val uiHandler = Handler(Looper.getMainLooper())
    private val bgPool = Executors.newCachedThreadPool()

    private val backStack = ArrayDeque<NavRoute>()
    private var currentRoute: NavRoute = NavRoute.Home(null)
    private var activeNpTab: NpTab = NpTab.LYRICS
    private var nowPlayingOpen = false
    private var userDraggingSeek = false
    private var activeLoadSeq = 0L

    private val progressTicker = object : Runnable {
        override fun run() {
            updateProgressUi()
            uiHandler.postDelayed(this, 90L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityYtmMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        player = YtmPlayerController.get(this)
        themeManager = YtmThemeManager(this)

        b.browseBackdropView.configureMode(browseSurface = true)
        b.npBackdropView.configureMode(browseSurface = false)

        setupStaticIconsAndFonts()
        setupInteractions()
        applyActiveTheme()
        refreshSidebarSavedLists()
        refreshDownloadBadges()

        player.addListener(this)
        player.downloadManager.addListener(this)

        // Sync initial player state if service was already playing in background
        onTrackChanged(player.currentTrack, player.currentCover, player.currentPalette, player.isPlayingOfflineFile)
        onPlaybackStateChanged(player.isPlaying, player.isBuffering)

        navigateTo(NavRoute.Home(null), pushToHistory = false)
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(progressTicker)
        uiHandler.post(progressTicker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(progressTicker)
    }

    override fun onDestroy() {
        player.removeListener(this)
        player.downloadManager.removeListener(this)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ Setup Icons, Fonts & Theme

    private fun setupStaticIconsAndFonts() {
        val lucide = YtmFonts.lucide(this)

        b.iconNavHome.typeface = lucide
        b.iconNavHome.text = YtmFonts.Icon.HOUSE

        b.iconNavExplore.typeface = lucide
        b.iconNavExplore.text = YtmFonts.Icon.COMPASS

        b.iconNavLibrary.typeface = lucide
        b.iconNavLibrary.text = YtmFonts.Icon.LIBRARY

        b.iconNavDownloads.typeface = lucide
        b.iconNavDownloads.text = YtmFonts.Icon.DOWNLOAD

        b.iconImportPlaylist.typeface = lucide
        b.iconImportPlaylist.text = YtmFonts.Icon.LINK

        b.iconSettings.typeface = lucide
        b.iconSettings.text = YtmFonts.Icon.SETTINGS

        b.btnNavBack.typeface = lucide
        b.btnNavBack.text = YtmFonts.Icon.CHEVRON_LEFT

        b.iconSearchBox.typeface = lucide
        b.iconSearchBox.text = YtmFonts.Icon.SEARCH

        b.btnClearSearch.typeface = lucide
        b.btnClearSearch.text = YtmFonts.Icon.X

        // Bottom player bar Lucide icons
        b.btnShuffle.typeface = lucide
        b.btnShuffle.text = YtmFonts.Icon.SHUFFLE

        b.btnPrev.typeface = lucide
        b.btnPrev.text = YtmFonts.Icon.SKIP_BACK

        b.iconPlayPause.typeface = lucide
        b.iconPlayPause.text = YtmFonts.Icon.PLAY

        b.btnNext.typeface = lucide
        b.btnNext.text = YtmFonts.Icon.SKIP_FORWARD

        b.btnRepeat.typeface = lucide
        b.btnRepeat.text = YtmFonts.Icon.REPEAT

        b.btnVolDown.typeface = lucide
        b.btnVolDown.text = YtmFonts.Icon.VOLUME_1

        b.btnVolUp.typeface = lucide
        b.btnVolUp.text = YtmFonts.Icon.VOLUME_2

        b.btnBarLike.typeface = lucide
        b.btnBarLike.text = YtmFonts.Icon.HEART

        b.btnBarDownload.typeface = lucide
        b.btnBarDownload.text = YtmFonts.Icon.DOWNLOAD

        b.btnBarMenu.typeface = lucide
        b.btnBarMenu.text = YtmFonts.Icon.ELLIPSIS_VERTICAL

        b.btnToggleLyrics.typeface = lucide
        b.btnToggleLyrics.text = YtmFonts.Icon.MIC_VOCAL

        b.btnToggleQueue.typeface = lucide
        b.btnToggleQueue.text = YtmFonts.Icon.LIST_MUSIC

        b.btnExpandNowPlaying.typeface = lucide
        b.btnExpandNowPlaying.text = YtmFonts.Icon.CHEVRON_UP

        // Now Playing sheet icons
        b.btnNpTheme.typeface = lucide
        b.btnNpTheme.text = YtmFonts.Icon.SPARKLES

        b.btnNpDownload.typeface = lucide
        b.btnNpDownload.text = YtmFonts.Icon.DOWNLOAD

        b.btnNpCollapse.typeface = lucide
        b.btnNpCollapse.text = YtmFonts.Icon.CHEVRON_DOWN

        clipRounded(b.barCoverThumb, 6f)
        b.btnPlayPauseCircle.background = circleDrawable(Color.WHITE)
    }

    private fun applyActiveTheme() {
        val store = player.libraryStore
        val preset = themeManager.getPreset(store.themeId)
        val light = store.lightMode
        val fontName = if (store.fontChoice == "Theme") preset.lyricsFont else store.fontChoice

        val reg = YtmFonts.uiRegular(this, fontName)
        val med = YtmFonts.uiMedium(this, fontName)
        val semi = YtmFonts.uiSemiBold(this, fontName)
        val bold = YtmFonts.uiBold(this, fontName)

        b.txtBrandTitle.typeface = YtmFonts.uiBold(this, "Google Sans Flex")
        b.lblNavHome.typeface = med
        b.lblNavExplore.typeface = med
        b.lblNavLibrary.typeface = med
        b.lblNavDownloads.typeface = med
        b.lblImportPlaylist.typeface = semi
        b.lblSettings.typeface = med
        b.editSearch.typeface = reg
        b.btnQuickTheme.typeface = semi
        b.btnQuickEq.typeface = semi
        b.barSongTitle.typeface = semi
        b.barSongSubtitle.typeface = reg
        b.txtTimeProgress.typeface = med
        b.npSongTitle.typeface = bold
        b.npSongArtist.typeface = med

        val baseBg = themeManager.baseBg(preset, light)
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)
        val accent = themeManager.resolveAccent(preset, player.currentPalette?.accentColor)

        b.rootContainer.setBackgroundColor(baseBg)
        b.sidebarContainer.setBackgroundColor(themeManager.sidebarBg(light))
        b.bottomPlayerBar.setBackgroundColor(themeManager.playerBarBg(preset, light))

        b.txtBrandTitle.setTextColor(ink)
        b.btnSidebarToggle.setTextColor(ink)
        b.btnNavBack.setTextColor(ink)
        b.btnNavRefresh.setTextColor(dim)
        b.editSearch.setTextColor(ink)
        b.editSearch.setHintTextColor(themeManager.textFaint(light))

        b.searchPillContainer.background = roundedDrawable(
            if (light) Color.argb(18, 0, 0, 0) else Color.argb(36, 255, 255, 255),
            20f,
            if (light) Color.argb(28, 0, 0, 0) else Color.argb(26, 255, 255, 255)
        )
        b.btnImportPlaylist.background = roundedDrawable(
            if (light) Color.argb(16, 0, 0, 0) else Color.argb(28, 255, 255, 255),
            10f
        )
        b.iconImportPlaylist.setTextColor(accent)
        b.lblImportPlaylist.setTextColor(ink)

        val eqLabel = if (store.eqEnabled) "Hi-Fi • ${store.eqPresetName}" else if (store.hifiOpusEnabled) "Hi-Fi" else "EQ Off"
        b.btnQuickEq.text = eqLabel
        b.btnQuickEq.setTextColor(if (store.hifiOpusEnabled || store.eqEnabled) Color.WHITE else ink)
        b.btnQuickEq.background = roundedDrawable(
            if (store.hifiOpusEnabled || store.eqEnabled) Color.argb(68, 255, 48, 72)
            else if (light) Color.argb(18, 0, 0, 0) else Color.argb(34, 255, 255, 255),
            16f
        )

        b.btnQuickTheme.text = "✦ ${preset.name}"
        b.btnQuickTheme.setTextColor(ink)
        b.btnQuickTheme.background = roundedDrawable(
            if (light) Color.argb(18, 0, 0, 0) else Color.argb(34, 255, 255, 255),
            16f
        )
        b.lblSettings.text = preset.name

        // Bottom player bar colors (always crisp dark when Now Playing is open, matching ytm-rs!)
        val barLight = light && !nowPlayingOpen
        val barInk = themeManager.textPrimary(barLight)
        val barDim = themeManager.textDim(barLight)
        if (nowPlayingOpen) {
            b.bottomPlayerBar.setBackgroundColor(Color.argb(220, 12, 10, 15))
        }
        b.barSongTitle.setTextColor(barInk)
        b.barSongSubtitle.setTextColor(barDim)
        b.btnPrev.setTextColor(barInk)
        b.btnNext.setTextColor(barInk)
        val volPillBg = roundedDrawable(
            if (barLight) Color.argb(24, 0, 0, 0) else Color.argb(38, 255, 255, 255),
            12f
        )
        b.btnVolDown.background = volPillBg
        b.btnVolDown.setTextColor(barInk)
        b.btnVolUp.background = roundedDrawable(
            if (barLight) Color.argb(24, 0, 0, 0) else Color.argb(38, 255, 255, 255),
            12f
        )
        b.btnVolUp.setTextColor(barInk)
        b.txtTimeProgress.setTextColor(barDim)
        b.btnPlayPauseCircle.background = circleDrawable(if (barLight) Color.rgb(20, 18, 26) else Color.WHITE)
        b.iconPlayPause.setTextColor(if (barLight) Color.WHITE else Color.rgb(15, 14, 19))

        b.playerSeekBar.progressTintList = android.content.res.ColorStateList.valueOf(
            if (nowPlayingOpen) Color.WHITE else accent
        )
        b.playerSeekBar.thumbTintList = b.playerSeekBar.progressTintList

        // Now Playing theme styling
        b.browseBackdropView.setTheme(preset, light)
        b.npBackdropView.setTheme(preset, false)
        b.npCoverView.setTheme(preset)
        b.karaokeLyricsView.setTheme(preset, store.fontChoice)

        b.npSourceBadge.background = roundedDrawable(Color.argb(46, 255, 255, 255), 13f)
        b.npTabGroup.background = roundedDrawable(Color.argb(42, 255, 255, 255), 16f)
        b.npMetaUnderCover.visibility = if (preset.showTitleUnderCover) View.VISIBLE else View.GONE
        b.npLeftCoverCol.visibility = if (preset.fullbleedLeftCover) View.INVISIBLE else View.VISIBLE

        applySidebarCollapseState()
        highlightActiveNavPill()
        updateNpTabStyles()
        updateTransportToggles(accent, barDim)
    }

    private fun applySidebarCollapseState() {
        val collapsed = player.libraryStore.sidebarCollapsed
        val params = b.sidebarContainer.layoutParams
        params.width = dp(if (collapsed) 64 else 198)
        b.sidebarContainer.layoutParams = params

        val vis = if (collapsed) View.GONE else View.VISIBLE
        b.imgBrandLogo.visibility = vis
        b.txtBrandTitle.visibility = vis
        b.lblNavHome.visibility = vis
        b.lblNavExplore.visibility = vis
        b.lblNavLibrary.visibility = vis
        b.lblNavDownloads.visibility = vis
        b.badgeDownloadsCount.visibility = if (!collapsed && player.downloadManager.getAllDownloads().isNotEmpty()) View.VISIBLE else View.GONE
        b.btnImportPlaylist.visibility = vis
        b.sidebarPlaylistsScroll.visibility = vis
        b.lblSettings.visibility = vis
    }

    private fun highlightActiveNavPill() {
        val light = player.libraryStore.lightMode
        val activeBg = roundedDrawable(if (light) Color.argb(26, 0, 0, 0) else Color.argb(38, 255, 255, 255), 10f)
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)

        val items = listOf(
            Triple(b.navHome, b.iconNavHome, b.lblNavHome) to (currentRoute is NavRoute.Home),
            Triple(b.navExplore, b.iconNavExplore, b.lblNavExplore) to (currentRoute is NavRoute.Explore || currentRoute is NavRoute.MoodCategory),
            Triple(b.navLibrary, b.iconNavLibrary, b.lblNavLibrary) to (currentRoute is NavRoute.Library && (currentRoute as NavRoute.Library).tabIdx != 0),
            Triple(b.navDownloads, b.iconNavDownloads, b.lblNavDownloads) to (currentRoute is NavRoute.Library && (currentRoute as NavRoute.Library).tabIdx == 0)
        )
        for ((views, active) in items) {
            views.first.background = if (active) activeBg else null
            views.second.setTextColor(if (active) ink else dim)
            views.third.setTextColor(if (active) ink else dim)
        }
    }

    // ------------------------------------------------------------------ Interactions

    private fun setupInteractions() {
        b.btnSidebarToggle.setOnClickListener {
            player.libraryStore.sidebarCollapsed = !player.libraryStore.sidebarCollapsed
            applySidebarCollapseState()
        }

        b.navHome.setOnClickListener {
            closeNowPlayingIfOpen()
            navigateTo(NavRoute.Home(null))
        }
        b.navExplore.setOnClickListener {
            closeNowPlayingIfOpen()
            navigateTo(NavRoute.Explore)
        }
        b.navLibrary.setOnClickListener {
            closeNowPlayingIfOpen()
            navigateTo(NavRoute.Library(tabIdx = 1))
        }
        b.navDownloads.setOnClickListener {
            closeNowPlayingIfOpen()
            navigateTo(NavRoute.Library(tabIdx = 0))
        }
        b.pillActiveDownload.setOnClickListener {
            closeNowPlayingIfOpen()
            navigateTo(NavRoute.Library(tabIdx = 0))
        }

        b.btnImportPlaylist.setOnClickListener { showImportPlaylistDialog() }

        val openEq = View.OnClickListener {
            EqualizerDialog.show(this, player.libraryStore, player.audioFx) {
                applyActiveTheme()
                updateNpCodecBadge()
            }
        }
        b.btnQuickEq.setOnClickListener(openEq)
        b.npSourceBadge.setOnClickListener(openEq)

        val openThemes = View.OnClickListener {
            ThemeStoreDialog.show(this, themeManager, player.libraryStore) {
                applyActiveTheme()
                renderCurrentRouteCachedOrReload()
            }
        }
        b.btnSidebarSettings.setOnClickListener(openThemes)
        b.btnQuickTheme.setOnClickListener(openThemes)
        b.btnNpTheme.setOnClickListener(openThemes)

        b.btnNavBack.setOnClickListener {
            if (nowPlayingOpen) {
                setNowPlayingOpen(false)
            } else if (backStack.isNotEmpty()) {
                val prev = backStack.removeLast()
                navigateTo(prev, pushToHistory = false)
            }
        }
        b.btnNavRefresh.setOnClickListener {
            navigateTo(currentRoute, pushToHistory = false)
        }

        b.editSearch.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                submitSearchInput(b.editSearch.text?.toString().orEmpty())
                true
            } else false
        }
        b.editSearch.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                b.btnClearSearch.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        b.btnClearSearch.setOnClickListener {
            b.editSearch.setText("")
            hideKeyboard()
        }

        // Player bar controls
        b.btnPlayPauseCircle.setOnClickListener { player.togglePlayPause() }
        b.btnPrev.setOnClickListener { player.skipPrevious() }
        b.btnNext.setOnClickListener { player.skipNext() }
        b.btnShuffle.setOnClickListener {
            player.toggleShuffle()
            applyActiveTheme()
        }
        b.btnRepeat.setOnClickListener {
            player.cycleRepeatMode()
            applyActiveTheme()
        }
        b.btnVolDown.setOnClickListener { player.adjustVolume(-1) }
        b.btnVolUp.setOnClickListener { player.adjustVolume(1) }

        b.barSongCenterCard.setOnClickListener {
            if (player.currentTrack != null) {
                setNowPlayingOpen(!nowPlayingOpen)
            }
        }
        b.btnExpandNowPlaying.setOnClickListener {
            if (player.currentTrack != null) {
                setNowPlayingOpen(!nowPlayingOpen)
            }
        }
        b.btnNpCollapse.setOnClickListener { setNowPlayingOpen(false) }

        b.btnToggleLyrics.setOnClickListener {
            if (player.currentTrack == null) return@setOnClickListener
            if (nowPlayingOpen && activeNpTab == NpTab.LYRICS) {
                setNowPlayingOpen(false)
            } else {
                activeNpTab = NpTab.LYRICS
                updateNpTabStyles()
                setNowPlayingOpen(true)
            }
        }
        b.btnToggleQueue.setOnClickListener {
            if (player.currentTrack == null) return@setOnClickListener
            if (nowPlayingOpen && activeNpTab == NpTab.QUEUE) {
                setNowPlayingOpen(false)
            } else {
                activeNpTab = NpTab.QUEUE
                updateNpTabStyles()
                rebuildQueuePanel()
                setNowPlayingOpen(true)
            }
        }

        b.btnBarLike.setOnClickListener {
            val t = player.currentTrack ?: return@setOnClickListener
            val liked = player.libraryStore.toggleLike(t)
            updateLikeAndDownloadButtons(t)
            Toast.makeText(this, if (liked) "Guardada en Me gusta" else "Quitada de Me gusta", Toast.LENGTH_SHORT).show()
        }

        val triggerCurrentDownload = View.OnClickListener {
            val t = player.currentTrack ?: return@OnClickListener
            handleDownloadClick(t)
        }
        b.btnBarDownload.setOnClickListener(triggerCurrentDownload)
        b.btnNpDownload.setOnClickListener(triggerCurrentDownload)

        b.btnBarMenu.setOnClickListener {
            val t = player.currentTrack ?: return@setOnClickListener
            showTrackContextMenu(t)
        }

        // Now Playing tabs
        b.tabNpLyrics.setOnClickListener {
            activeNpTab = NpTab.LYRICS
            updateNpTabStyles()
        }
        b.tabNpQueue.setOnClickListener {
            activeNpTab = NpTab.QUEUE
            rebuildQueuePanel()
            updateNpTabStyles()
        }
        b.tabNpRelated.setOnClickListener {
            activeNpTab = NpTab.RELATED
            rebuildRelatedPanel()
            updateNpTabStyles()
        }

        b.karaokeLyricsView.onSeekRequested = { ms ->
            player.seekToMs(ms)
        }

        b.playerSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player.durationMs()
                    val pos = ((progress / 1000f) * dur).toInt()
                    b.txtTimeProgress.text = "${fmtMs(pos)} / ${fmtMs(dur)}"
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userDraggingSeek = true
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                userDraggingSeek = false
                val dur = player.durationMs()
                if (dur > 0 && seekBar != null) {
                    val targetMs = ((seekBar.progress / 1000f) * dur).toInt()
                    player.seekToMs(targetMs)
                }
            }
        })
    }

    private fun submitSearchInput(rawInput: String) {
        val q = rawInput.trim()
        if (q.isEmpty()) return
        hideKeyboard()
        closeNowPlayingIfOpen()

        // Check if user pasted a YouTube Music playlist/album link or ID directly!
        val direct = player.innerTube.extractDirectTarget(q)
        if (direct != null) {
            val (kind, id) = direct
            navigateTo(NavRoute.CollectionPage(id = id, isAlbum = kind == CardKind.ALBUM))
            return
        }
        navigateTo(NavRoute.Search(q, 0))
    }

    // ------------------------------------------------------------------ Navigation & Pages

    private fun navigateTo(route: NavRoute, pushToHistory: Boolean = true) {
        if (pushToHistory && route != currentRoute) {
            backStack.addLast(currentRoute)
            while (backStack.size > 25) backStack.removeFirst()
        }
        currentRoute = route
        b.btnNavBack.alpha = if (backStack.isNotEmpty()) 1.0f else 0.35f
        highlightActiveNavPill()
        b.pageScrollView.scrollTo(0, 0)

        val seq = ++activeLoadSeq
        when (route) {
            is NavRoute.Home -> loadHomePage(route, seq)
            is NavRoute.Explore -> loadExplorePage(seq)
            is NavRoute.MoodCategory -> loadMoodCategoryPage(route, seq)
            is NavRoute.Search -> loadSearchPage(route, seq)
            is NavRoute.CollectionPage -> loadCollectionPage(route, seq)
            is NavRoute.ArtistPage -> loadArtistPage(route, seq)
            is NavRoute.Library -> renderLibraryPage(route.tabIdx)
        }
    }

    private fun renderCurrentRouteCachedOrReload() {
        navigateTo(currentRoute, pushToHistory = false)
    }

    private fun loadHomePage(route: NavRoute.Home, seq: Long) {
        setPageLoading(true)
        bgPool.execute {
            val res = runCatching { player.innerTube.fetchHome(route.chipParams) }
            uiHandler.post {
                if (seq != activeLoadSeq) return@post
                setPageLoading(false)
                b.pageContentContainer.removeAllViews()
                val feed = res.getOrNull()
                if (feed == null || feed.shelves.isEmpty()) {
                    renderOfflineFallbackBanner("Sin conexión a internet — Tus descargas están listas para sonar offline")
                    renderDownloadsSectionInContainer(b.pageContentContainer)
                    return@post
                }
                if (feed.chips.isNotEmpty()) {
                    b.pageContentContainer.addView(buildChipsRow(feed.chips) { chip ->
                        navigateTo(NavRoute.Home(chip.params))
                    })
                }
                for (shelf in feed.shelves) {
                    renderShelf(b.pageContentContainer, shelf)
                }
            }
        }
    }

    private fun loadExplorePage(seq: Long) {
        setPageLoading(true)
        bgPool.execute {
            val shelvesRes = runCatching { player.innerTube.fetchExplore() }
            val moodsRes = runCatching { player.innerTube.fetchMoodGroups() }
            uiHandler.post {
                if (seq != activeLoadSeq) return@post
                setPageLoading(false)
                b.pageContentContainer.removeAllViews()

                addSectionTitle(b.pageContentContainer, "Explore YouTube Music", null)
                val shelves = shelvesRes.getOrDefault(emptyList())
                val moods = moodsRes.getOrDefault(emptyList())

                if (shelves.isEmpty() && moods.isEmpty()) {
                    renderOfflineFallbackBanner("Sin conexión — Mostrando tus canciones descargadas")
                    renderDownloadsSectionInContainer(b.pageContentContainer)
                    return@post
                }
                shelves.take(3).forEach { renderShelf(b.pageContentContainer, it) }
                for (group in moods) {
                    addSectionTitle(b.pageContentContainer, group.title, null)
                    b.pageContentContainer.addView(buildMoodGrid(group.moods))
                }
                shelves.drop(3).forEach { renderShelf(b.pageContentContainer, it) }
            }
        }
    }

    private fun loadMoodCategoryPage(route: NavRoute.MoodCategory, seq: Long) {
        setPageLoading(true)
        bgPool.execute {
            val res = runCatching { player.innerTube.fetchMoodCategory(route.params) }
            uiHandler.post {
                if (seq != activeLoadSeq) return@post
                setPageLoading(false)
                b.pageContentContainer.removeAllViews()
                addSectionTitle(b.pageContentContainer, route.title, "Explorar categoría")
                val shelves = res.getOrDefault(emptyList())
                if (shelves.isEmpty()) {
                    addEmptyNotice(b.pageContentContainer, "No se pudo cargar la categoría.")
                } else {
                    shelves.forEach { renderShelf(b.pageContentContainer, it) }
                }
            }
        }
    }

    private fun loadSearchPage(route: NavRoute.Search, seq: Long) {
        setPageLoading(true)
        val filterLabels = listOf("Songs", "Albums", "Artists", "Playlists", "Community playlists")
        val filterParams = listOf(
            YtmInnerTubeClient.FILTER_SONGS,
            YtmInnerTubeClient.FILTER_ALBUMS,
            YtmInnerTubeClient.FILTER_ARTISTS,
            YtmInnerTubeClient.FILTER_PLAYLISTS,
            YtmInnerTubeClient.FILTER_COMMUNITY
        )
        bgPool.execute {
            val idx = route.filterIdx.coerceIn(0, filterParams.lastIndex)
            val tracks = if (idx == 0) runCatching { player.innerTube.searchSongs(route.query) }.getOrDefault(emptyList()) else emptyList()
            val cards = if (idx > 0) runCatching { player.innerTube.searchCards(route.query, filterParams[idx]) }.getOrDefault(emptyList()) else emptyList()
            uiHandler.post {
                if (seq != activeLoadSeq) return@post
                setPageLoading(false)
                b.pageContentContainer.removeAllViews()

                // Filter chips
                val chips = filterLabels.mapIndexed { i, lbl -> YtmChip(lbl, i.toString(), i == idx) }
                b.pageContentContainer.addView(buildChipsRow(chips) { tapped ->
                    val nextIdx = tapped.params?.toIntOrNull() ?: 0
                    navigateTo(NavRoute.Search(route.query, nextIdx), pushToHistory = false)
                })

                if (idx == 0) {
                    if (tracks.isEmpty()) {
                        // Search offline downloads too!
                        val localHits = player.downloadManager.getAllDownloads()
                            .map { it.track }
                            .filter { it.title.contains(route.query, true) || it.artist.contains(route.query, true) }
                        if (localHits.isNotEmpty()) {
                            addSectionTitle(b.pageContentContainer, "En tus descargas offline", null)
                            localHits.forEachIndexed { tIdx, tr ->
                                b.pageContentContainer.addView(buildTrackRow(tr, localHits, tIdx))
                            }
                        } else {
                            addEmptyNotice(b.pageContentContainer, "No se encontraron canciones para \"${route.query}\".")
                        }
                    } else {
                        tracks.forEachIndexed { tIdx, tr ->
                            b.pageContentContainer.addView(buildTrackRow(tr, tracks, tIdx))
                        }
                    }
                } else {
                    if (cards.isEmpty()) {
                        addEmptyNotice(b.pageContentContainer, "Sin resultados en ${filterLabels[idx]}.")
                    } else {
                        b.pageContentContainer.addView(buildWrapCardGrid(cards))
                    }
                }
            }
        }
    }

    private fun loadCollectionPage(route: NavRoute.CollectionPage, seq: Long) {
        setPageLoading(true)
        bgPool.execute {
            val res = runCatching {
                if (route.isAlbum) player.innerTube.fetchAlbum(route.id)
                else player.innerTube.fetchPlaylist(route.id)
            }
            uiHandler.post {
                if (seq != activeLoadSeq) return@post
                setPageLoading(false)
                b.pageContentContainer.removeAllViews()
                val col = res.getOrNull()
                if (col == null) {
                    // Check if any offline tracks belong to this listId
                    val offlineTracks = player.downloadManager.getAllDownloads()
                        .filter { it.listId == route.id }
                        .map { it.track }
                    if (offlineTracks.isNotEmpty()) {
                        renderCollectionHeaderAndTracks(
                            YtmCollection(
                                id = route.id,
                                title = "Descarga Offline",
                                subtitle = "${offlineTracks.size} canciones guardadas",
                                thumbUrl = offlineTracks.first().thumbUrl,
                                isAlbum = route.isAlbum,
                                tracks = offlineTracks
                            )
                        )
                    } else {
                        addEmptyNotice(b.pageContentContainer, "No se pudo abrir la lista (${res.exceptionOrNull()?.message ?: "Verifica tu conexión"}).")
                    }
                    return@post
                }
                renderCollectionHeaderAndTracks(col)
            }
        }
    }

    private fun loadArtistPage(route: NavRoute.ArtistPage, seq: Long) {
        setPageLoading(true)
        bgPool.execute {
            val res = runCatching { player.innerTube.fetchArtist(route.artistId) }
            uiHandler.post {
                if (seq != activeLoadSeq) return@post
                setPageLoading(false)
                b.pageContentContainer.removeAllViews()
                val pair = res.getOrNull()
                if (pair == null) {
                    addEmptyNotice(b.pageContentContainer, "No se pudo cargar el artista.")
                    return@post
                }
                addSectionTitle(b.pageContentContainer, pair.first, "Artista")
                pair.second.forEach { renderShelf(b.pageContentContainer, it) }
            }
        }
    }

    private fun renderLibraryPage(tabIdx: Int) {
        setPageLoading(false)
        b.pageContentContainer.removeAllViews()

        val tabs = listOf(
            "⬇ Downloads (${player.downloadManager.getAllDownloads().size})",
            "♡ Liked songs (${player.libraryStore.getLikedSongs().size})",
            "📚 Saved lists (${player.libraryStore.getSavedCollections().size})",
            "🕒 History (${player.libraryStore.getHistory().size})"
        )
        val chips = tabs.mapIndexed { i, title -> YtmChip(title, i.toString(), i == tabIdx) }
        b.pageContentContainer.addView(buildChipsRow(chips) { tapped ->
            val idx = tapped.params?.toIntOrNull() ?: 0
            navigateTo(NavRoute.Library(idx), pushToHistory = false)
        })

        when (tabIdx) {
            0 -> renderDownloadsSectionInContainer(b.pageContentContainer)
            1 -> {
                val liked = player.libraryStore.getLikedSongs()
                if (liked.isEmpty()) {
                    addEmptyNotice(b.pageContentContainer, "Aún no tienes canciones en Me gusta. Toca ♡ en cualquier canción.")
                } else {
                    b.pageContentContainer.addView(buildListActionBar(liked, "liked", "Liked Songs"))
                    liked.forEachIndexed { idx, t ->
                        b.pageContentContainer.addView(buildTrackRow(t, liked, idx))
                    }
                }
            }
            2 -> {
                val saved = player.libraryStore.getSavedCollections()
                if (saved.isEmpty()) {
                    addEmptyNotice(b.pageContentContainer, "Guarda tus álbumes o importa playlists con 'Importar Playlist' en la barra lateral.")
                } else {
                    b.pageContentContainer.addView(buildWrapCardGrid(saved))
                }
            }
            3 -> {
                val hist = player.libraryStore.getHistory()
                if (hist.isEmpty()) {
                    addEmptyNotice(b.pageContentContainer, "Aquí aparecerán las canciones que escuches en el carro.")
                } else {
                    hist.forEachIndexed { idx, t ->
                        b.pageContentContainer.addView(buildTrackRow(t, hist, idx))
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ 1:1 UI Builders

    private fun renderDownloadsSectionInContainer(container: LinearLayout) {
        val downloads = player.downloadManager.getAllDownloads()
        val mb = String.format(Locale.US, "%.1f MB", player.downloadManager.totalBytesUsed() / (1024.0 * 1024.0))
        val activeCnt = player.downloadManager.activeDownloadCount()
        val sub = buildString {
            append("${downloads.size} canciones offline • $mb • Audio M4A + Portadas HD + Letras Karaoke LRC")
            if (activeCnt > 0) append(" • Descargando $activeCnt…")
        }
        addSectionTitle(container, "Biblioteca Offline (Sin Internet)", sub)

        if (downloads.isEmpty()) {
            addEmptyNotice(
                container,
                "Toca el botón ⬇ en cualquier canción, álbum o playlist para guardar el audio M4A original, la portada en alta resolución y la letra sincronizada para manejar sin datos."
            )
            return
        }

        val albumGroups = groupDownloadsByAlbum(downloads)
        val artistGroups = groupDownloadsByArtist(downloads)

        // Sub-filter chips: Álbumes (Galería) | Artistas (Galería) | Todas las canciones
        val filterChips = listOf(
            YtmChip("💿 Álbumes (${albumGroups.size})", "ALBUMS", downloadsFilter == DownloadsFilter.ALBUMS),
            YtmChip("🎤 Artistas (${artistGroups.size})", "ARTISTS", downloadsFilter == DownloadsFilter.ARTISTS),
            YtmChip("🎵 Canciones (${downloads.size})", "SONGS", downloadsFilter == DownloadsFilter.SONGS)
        )
        container.addView(buildChipsRow(filterChips) { chip ->
            downloadsFilter = when (chip.params) {
                "ARTISTS" -> DownloadsFilter.ARTISTS
                "SONGS" -> DownloadsFilter.SONGS
                else -> DownloadsFilter.ALBUMS
            }
            selectedOfflineAlbumKey = null
            selectedOfflineArtistKey = null
            renderCurrentRouteCachedOrReload()
        })

        when (downloadsFilter) {
            DownloadsFilter.ALBUMS -> {
                val chosenKey = selectedOfflineAlbumKey
                val chosenEntries = if (chosenKey != null) albumGroups[chosenKey] else null
                if (chosenKey != null && !chosenEntries.isNullOrEmpty()) {
                    renderOfflineGroupDetail(
                        container = container,
                        groupTitle = chosenKey,
                        groupSubtitle = "${chosenEntries.first().track.artist} • ${chosenEntries.size} canciones offline",
                        entries = chosenEntries,
                        backLabel = "← Volver a Álbumes",
                        roundCover = false
                    ) {
                        selectedOfflineAlbumKey = null
                        renderCurrentRouteCachedOrReload()
                    }
                } else {
                    val allTracks = downloads.map { it.track }
                    container.addView(buildListActionBar(allTracks, null, null, showDownloadAll = false))
                    container.addView(buildOfflineGalleryGrid(
                        groups = albumGroups,
                        round = false,
                        onOpenGroup = { key ->
                            selectedOfflineAlbumKey = key
                            renderCurrentRouteCachedOrReload()
                        },
                        onLongPressGroup = { key, items ->
                            confirmDeleteOfflineGroup(key, items, isArtist = false)
                        }
                    ))
                }
            }
            DownloadsFilter.ARTISTS -> {
                val chosenKey = selectedOfflineArtistKey
                val chosenEntries = if (chosenKey != null) artistGroups[chosenKey] else null
                if (chosenKey != null && !chosenEntries.isNullOrEmpty()) {
                    renderOfflineGroupDetail(
                        container = container,
                        groupTitle = chosenKey,
                        groupSubtitle = "${chosenEntries.size} canciones descargadas offline",
                        entries = chosenEntries,
                        backLabel = "← Volver a Artistas",
                        roundCover = true
                    ) {
                        selectedOfflineArtistKey = null
                        renderCurrentRouteCachedOrReload()
                    }
                } else {
                    val allTracks = downloads.map { it.track }
                    container.addView(buildListActionBar(allTracks, null, null, showDownloadAll = false))
                    container.addView(buildOfflineGalleryGrid(
                        groups = artistGroups,
                        round = true,
                        onOpenGroup = { key ->
                            selectedOfflineArtistKey = key
                            renderCurrentRouteCachedOrReload()
                        },
                        onLongPressGroup = { key, items ->
                            confirmDeleteOfflineGroup(key, items, isArtist = true)
                        }
                    ))
                }
            }
            DownloadsFilter.SONGS -> {
                val tracks = downloads.map { it.track }
                container.addView(buildListActionBar(tracks, null, null, showDownloadAll = false))
                downloads.forEachIndexed { idx, entry ->
                    container.addView(buildTrackRow(entry.track, tracks, idx, offlineEntry = entry))
                }
            }
        }
    }

    private fun groupDownloadsByAlbum(downloads: List<DownloadedEntry>): LinkedHashMap<String, List<DownloadedEntry>> {
        val grouped = LinkedHashMap<String, MutableList<DownloadedEntry>>()
        for (e in downloads) {
            val key = e.listTitle?.takeIf { it.isNotBlank() }
                ?: e.track.album?.takeIf { it.isNotBlank() }
                ?: "Sencillos descargados"
            grouped.getOrPut(key) { mutableListOf() }.add(e)
        }
        val out = LinkedHashMap<String, List<DownloadedEntry>>()
        grouped.entries.sortedByDescending { it.value.size }.forEach { (k, v) -> out[k] = v }
        return out
    }

    private fun groupDownloadsByArtist(downloads: List<DownloadedEntry>): LinkedHashMap<String, List<DownloadedEntry>> {
        val grouped = LinkedHashMap<String, MutableList<DownloadedEntry>>()
        for (e in downloads) {
            val primaryArtist = e.track.artist
                .substringBefore(",")
                .substringBefore(" y ")
                .substringBefore(" & ")
                .trim()
                .ifBlank { "Artista desconocido" }
            grouped.getOrPut(primaryArtist) { mutableListOf() }.add(e)
        }
        val out = LinkedHashMap<String, List<DownloadedEntry>>()
        grouped.entries.sortedByDescending { it.value.size }.forEach { (k, v) -> out[k] = v }
        return out
    }

    private fun buildOfflineGalleryGrid(
        groups: Map<String, List<DownloadedEntry>>,
        round: Boolean,
        onOpenGroup: (String) -> Unit,
        onLongPressGroup: (String, List<DownloadedEntry>) -> Unit
    ): LinearLayout {
        val light = player.libraryStore.lightMode
        val preset = themeManager.getPreset(player.libraryStore.themeId)
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)
        val cols = 4
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        var row: LinearLayout? = null
        val keys = groups.keys.toList()
        for ((idx, key) in keys.withIndex()) {
            val items = groups[key] ?: continue
            val first = items.first()
            if (idx % cols == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(16)
                    }
                }
                wrapper.addView(row)
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
                setOnClickListener { onOpenGroup(key) }
                setOnLongClickListener {
                    onLongPressGroup(key, items)
                    true
                }
            }
            val imgFrame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(156), dp(156)).apply {
                    if (round) gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val cover = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(if (light) Color.rgb(225, 222, 232) else Color.rgb(32, 28, 40))
            }
            clipRounded(cover, if (round) 90f else preset.cardRadiusDp)
            player.imageCache.loadInto(cover, first.track.highResThumbUrl, first.coverPath, 320)
            imgFrame.addView(cover)

            // Song count badge on album/artist cover
            imgFrame.addView(TextView(this).apply {
                text = "${items.size} ♪"
                textSize = 11f
                typeface = YtmFonts.uiBold(context)
                setTextColor(Color.WHITE)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                background = roundedDrawable(Color.argb(195, 16, 14, 22), 10f)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = dp(7)
                    bottomMargin = dp(7)
                }
            })
            card.addView(imgFrame)

            card.addView(TextView(this).apply {
                text = key
                textSize = 13.5f
                setTextColor(ink)
                typeface = YtmFonts.uiBold(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = if (round) Gravity.CENTER_HORIZONTAL else Gravity.START
                setPadding(0, dp(7), 0, 0)
            })
            val subText = if (round) {
                "${items.size} ${if (items.size == 1) "canción" else "canciones"} offline"
            } else {
                val artistLbl = first.track.artist.takeIf { it.isNotBlank() && it != "YouTube Music" } ?: "${items.size} pistas"
                "$artistLbl • ${items.size} offline"
            }
            card.addView(TextView(this).apply {
                text = subText
                textSize = 11.5f
                setTextColor(dim)
                typeface = YtmFonts.uiRegular(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = if (round) Gravity.CENTER_HORIZONTAL else Gravity.START
            })
            row?.addView(card)
        }
        val rem = keys.size % cols
        if (rem != 0 && row != null) {
            repeat(cols - rem) {
                row.addView(Space(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(10), 1f).apply { marginEnd = dp(12) }
                })
            }
        }
        return wrapper
    }

    private fun renderOfflineGroupDetail(
        container: LinearLayout,
        groupTitle: String,
        groupSubtitle: String,
        entries: List<DownloadedEntry>,
        backLabel: String,
        roundCover: Boolean,
        onBack: () -> Unit
    ) {
        val light = player.libraryStore.lightMode
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)

        // Back pill
        container.addView(TextView(this).apply {
            text = backLabel
            textSize = 13f
            typeface = YtmFonts.uiSemiBold(context)
            setTextColor(ink)
            setPadding(dp(12), dp(7), dp(14), dp(7))
            background = roundedDrawable(if (light) Color.argb(20, 0, 0, 0) else Color.argb(34, 255, 255, 255), 14f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
            setOnClickListener { onBack() }
        })

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        val coverImg = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(130), dp(130))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.rgb(34, 30, 42))
        }
        clipRounded(coverImg, if (roundCover) 70f else 12f)
        val first = entries.first()
        player.imageCache.loadInto(coverImg, first.track.highResThumbUrl, first.coverPath, 400)
        headerRow.addView(coverImg)

        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(16)
            }
        }
        metaCol.addView(TextView(this).apply {
            text = if (roundCover) "ARTISTA OFFLINE" else "ÁLBUM OFFLINE"
            textSize = 11f
            setTextColor(Color.rgb(46, 204, 113))
            typeface = YtmFonts.uiBold(context)
        })
        metaCol.addView(TextView(this).apply {
            text = groupTitle
            textSize = 22f
            setTextColor(ink)
            typeface = YtmFonts.uiBold(context)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        metaCol.addView(TextView(this).apply {
            text = groupSubtitle
            textSize = 13f
            setTextColor(dim)
            typeface = YtmFonts.uiRegular(context)
            setPadding(0, dp(2), 0, dp(8))
        })
        val tracks = entries.map { it.track }
        val actionBar = buildListActionBar(tracks, null, null, showDownloadAll = false)
        val deleteBtn = buildActionPill(
            icon = YtmFonts.Icon.TRASH_2,
            label = if (roundCover) "Eliminar artista" else "Eliminar álbum",
            bgColor = Color.argb(46, 239, 68, 68),
            fgColor = Color.rgb(252, 165, 165)
        ) {
            confirmDeleteOfflineGroup(groupTitle, entries, isArtist = roundCover) {
                onBack()
            }
        }
        actionBar.addView(deleteBtn)
        metaCol.addView(actionBar)
        headerRow.addView(metaCol)
        container.addView(headerRow)

        entries.forEachIndexed { idx, entry ->
            container.addView(buildTrackRow(entry.track, tracks, idx, showTrackNumber = !roundCover, offlineEntry = entry))
        }
    }

    private fun confirmDeleteOfflineGroup(
        groupTitle: String,
        entries: List<DownloadedEntry>,
        isArtist: Boolean,
        onDeleted: (() -> Unit)? = null
    ) {
        if (entries.isEmpty()) return
        val totalMb = String.format(Locale.US, "%.1f MB", entries.sumOf { it.sizeBytes } / (1024.0 * 1024.0))
        val title = if (isArtist) "¿Eliminar canciones de $groupTitle?" else "¿Eliminar álbum completo?"
        val msg = "Se eliminarán ${entries.size} ${if (entries.size == 1) "canción" else "canciones"} ($totalMb) de \"$groupTitle\" del almacenamiento offline (audio, portadas y letras)."
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar todo") { _, _ ->
                val count = player.downloadManager.deleteDownloads(entries.map { it.track.id })
                Toast.makeText(
                    this,
                    "Eliminadas $count canciones de \"$groupTitle\" ($totalMb liberados)",
                    Toast.LENGTH_SHORT
                ).show()
                if (onDeleted != null) {
                    onDeleted()
                } else {
                    renderCurrentRouteCachedOrReload()
                }
            }
            .show()
    }

    private fun renderCollectionHeaderAndTracks(col: YtmCollection) {
        val light = player.libraryStore.lightMode
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }

        val coverImg = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(146), dp(146))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.rgb(34, 30, 42))
        }
        clipRounded(coverImg, 12f)
        val localCover = col.tracks.firstOrNull()?.let { player.downloadManager.getEntry(it.id)?.coverPath }
        player.imageCache.loadInto(coverImg, col.highResThumbUrl, localCover, 400)
        headerRow.addView(coverImg)

        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(18)
            }
        }
        metaCol.addView(TextView(this).apply {
            text = if (col.isAlbum) "ALBUM" else "PLAYLIST"
            textSize = 11f
            setTextColor(dim)
            typeface = YtmFonts.uiBold(context)
        })
        metaCol.addView(TextView(this).apply {
            text = col.title
            textSize = 23f
            setTextColor(ink)
            typeface = YtmFonts.uiBold(context)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        metaCol.addView(TextView(this).apply {
            text = "${col.subtitle} • ${col.tracks.size} canciones"
            textSize = 13.5f
            setTextColor(dim)
            typeface = YtmFonts.uiRegular(context)
            setPadding(0, dp(3), 0, dp(10))
        })

        val actionsBar = buildListActionBar(col.tracks, col.id, col.title, showDownloadAll = true, saveCard = YtmCard(
            id = col.id,
            title = col.title,
            subtitle = col.subtitle,
            thumbUrl = col.thumbUrl,
            kind = if (col.isAlbum) CardKind.ALBUM else CardKind.PLAYLIST
        ))
        metaCol.addView(actionsBar)
        headerRow.addView(metaCol)

        b.pageContentContainer.addView(headerRow)

        col.tracks.forEachIndexed { idx, track ->
            b.pageContentContainer.addView(
                buildTrackRow(
                    track = track,
                    contextList = col.tracks,
                    indexInList = idx,
                    showTrackNumber = col.isAlbum,
                    listId = col.id,
                    listTitle = col.title
                )
            )
        }
    }

    private fun buildListActionBar(
        tracks: List<YtmTrack>,
        listId: String?,
        listTitle: String?,
        showDownloadAll: Boolean = true,
        saveCard: YtmCard? = null
    ): LinearLayout {
        val light = player.libraryStore.lightMode
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }

        // Primary Play Button (Solid white pill in dark mode, matching ytm-rs!)
        val playBtn = buildActionPill(
            icon = YtmFonts.Icon.PLAY,
            label = "Play",
            bgColor = if (light) Color.rgb(20, 18, 26) else Color.WHITE,
            fgColor = if (light) Color.WHITE else Color.rgb(15, 14, 19)
        ) {
            player.playTrackList(tracks, 0, shuffleStart = false)
        }
        row.addView(playBtn)

        // Shuffle Button
        val shuffleBtn = buildActionPill(
            icon = YtmFonts.Icon.SHUFFLE,
            label = "Shuffle",
            bgColor = if (light) Color.argb(22, 0, 0, 0) else Color.argb(38, 255, 255, 255),
            fgColor = themeManager.textPrimary(light)
        ) {
            player.playTrackList(tracks, 0, shuffleStart = true)
        }
        row.addView(shuffleBtn)

        // Download All (Audio + HD Cover + Synced Lyrics)
        if (showDownloadAll && tracks.isNotEmpty()) {
            val allDone = tracks.all { player.downloadManager.isDownloaded(it.id) }
            val dlBtn = buildActionPill(
                icon = if (allDone) YtmFonts.Icon.CHECK else YtmFonts.Icon.DOWNLOAD,
                label = if (allDone) "Descargado (${tracks.size})" else "Descargar todo + Letras",
                bgColor = if (allDone) Color.argb(55, 46, 204, 113) else Color.argb(48, 255, 48, 72),
                fgColor = if (light && !allDone) Color.rgb(190, 24, 48) else Color.WHITE
            ) {
                player.downloadManager.enqueueCollection(tracks, listId, listTitle)
                Toast.makeText(
                    this,
                    "Descargando ${tracks.size} canciones con portada HD y letras sincronizadas…",
                    Toast.LENGTH_SHORT
                ).show()
            }
            row.addView(dlBtn)
        }

        // Save Album / Playlist to local sidebar
        if (saveCard != null) {
            val isSaved = player.libraryStore.isCollectionSaved(saveCard.id)
            val saveBtn = buildActionPill(
                icon = if (isSaved) YtmFonts.Icon.CHECK else YtmFonts.Icon.HEART,
                label = if (isSaved) "En Biblioteca" else "Guardar",
                bgColor = if (light) Color.argb(22, 0, 0, 0) else Color.argb(34, 255, 255, 255),
                fgColor = themeManager.textPrimary(light)
            ) {
                val nowSaved = player.libraryStore.toggleSaveCollection(saveCard)
                refreshSidebarSavedLists()
                renderCurrentRouteCachedOrReload()
                Toast.makeText(
                    this,
                    if (nowSaved) "Guardado en tu barra lateral" else "Quitado de Biblioteca",
                    Toast.LENGTH_SHORT
                ).show()
            }
            row.addView(saveBtn)
        }

        return row
    }

    private fun buildActionPill(
        icon: String,
        label: String,
        bgColor: Int,
        fgColor: Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(15), dp(8))
            background = roundedDrawable(bgColor, 18f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(9)
            }
            addView(TextView(context).apply {
                text = icon
                typeface = YtmFonts.lucide(context)
                textSize = 13.5f
                setTextColor(fgColor)
            })
            addView(TextView(context).apply {
                text = label
                typeface = YtmFonts.uiSemiBold(context)
                textSize = 13f
                setTextColor(fgColor)
                setPadding(dp(7), 0, 0, 0)
            })
            setOnClickListener { onClick() }
        }
    }

    private fun renderShelf(container: LinearLayout, shelf: YtmShelf) {
        addSectionTitle(container, shelf.title, shelf.strapline)

        if (shelf.isSongGrid && shelf.tracks.isNotEmpty()) {
            // Exact 2-Column `Song mixes` compact track grid from hero.webp!
            val tracks = shelf.tracks.take(10)
            val twoColWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                }
            }
            var i = 0
            while (i < tracks.size) {
                val pairRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val leftView = buildTrackRow(tracks[i], tracks, i, compact = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                }
                pairRow.addView(leftView)

                if (i + 1 < tracks.size) {
                    val rightView = buildTrackRow(tracks[i + 1], tracks, i + 1, compact = true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = dp(6)
                        }
                    }
                    pairRow.addView(rightView)
                } else {
                    pairRow.addView(Space(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(10), 1f).apply { marginStart = dp(6) }
                    })
                }
                twoColWrap.addView(pairRow)
                i += 2
            }
            container.addView(twoColWrap)
        } else if (shelf.cards.isNotEmpty()) {
            val hScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(16)
                }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (card in shelf.cards) {
                row.addView(buildCoverCard(card, dp(144)))
            }
            hScroll.addView(row)
            container.addView(hScroll)
        }
    }

    private fun buildCoverCard(card: YtmCard, widthPx: Int): LinearLayout {
        val light = player.libraryStore.lightMode
        val preset = themeManager.getPreset(player.libraryStore.themeId)
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(14)
            }
            setOnClickListener { handleCardClick(card) }
            setOnLongClickListener {
                card.track?.let { showTrackContextMenu(it) }
                true
            }
        }

        val imgFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(widthPx, widthPx)
        }
        val img = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(if (light) Color.rgb(225, 222, 232) else Color.rgb(32, 28, 40))
        }
        clipRounded(img, if (card.round) 90f else preset.cardRadiusDp)
        val localCover = card.track?.let { player.downloadManager.getEntry(it.id)?.coverPath }
        player.imageCache.loadInto(img, card.highResThumbUrl, localCover, 300)
        imgFrame.addView(img)

        // Downloaded badge on song cards
        if (card.track != null && player.downloadManager.isDownloaded(card.track.id)) {
            imgFrame.addView(TextView(this).apply {
                text = "✓"
                textSize = 11f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = circleDrawable(Color.rgb(39, 174, 96))
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = dp(6)
                    bottomMargin = dp(6)
                }
            })
        }
        box.addView(imgFrame)

        box.addView(TextView(this).apply {
            text = card.title
            textSize = 13.5f
            setTextColor(ink)
            typeface = YtmFonts.uiSemiBold(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (card.round) Gravity.CENTER_HORIZONTAL else Gravity.START
            setPadding(0, dp(7), 0, 0)
        })
        box.addView(TextView(this).apply {
            text = card.subtitle
            textSize = 12f
            setTextColor(dim)
            typeface = YtmFonts.uiRegular(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = if (card.round) Gravity.CENTER_HORIZONTAL else Gravity.START
            setPadding(0, dp(1), 0, 0)
        })
        return box
    }

    private fun buildWrapCardGrid(cards: List<YtmCard>): LinearLayout {
        val cols = 4
        val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        for ((idx, card) in cards.withIndex()) {
            if (idx % cols == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(14)
                    }
                }
                wrapper.addView(row)
            }
            val cardView = buildCoverCard(card, dp(152))
            row?.addView(cardView)
        }
        return wrapper
    }

    private fun buildTrackRow(
        track: YtmTrack,
        contextList: List<YtmTrack>,
        indexInList: Int,
        compact: Boolean = false,
        showTrackNumber: Boolean = false,
        listId: String? = null,
        listTitle: String? = null,
        offlineEntry: DownloadedEntry? = null
    ): LinearLayout {
        val light = player.libraryStore.lightMode
        val ink = themeManager.textPrimary(light)
        val dim = themeManager.textDim(light)
        val isCurrent = player.currentTrack?.id == track.id
        val accent = themeManager.resolveAccent(themeManager.getPreset(player.libraryStore.themeId), player.currentPalette?.accentColor)

        val entry = offlineEntry ?: player.downloadManager.getEntry(track.id)
        val downloaded = entry != null
        val downloadingPct = player.downloadManager.getProgress(track.id)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(if (compact) 6 else 7), dp(8), dp(if (compact) 6 else 7))
            background = if (isCurrent) {
                roundedDrawable(if (light) Color.argb(24, 255, 48, 72) else Color.argb(38, 255, 255, 255), 8f)
            } else {
                null
            }
            setOnClickListener {
                player.playTrackList(contextList, indexInList, shuffleStart = false)
            }
            setOnLongClickListener {
                showTrackContextMenu(track, listId, listTitle)
                true
            }
        }

        if (showTrackNumber) {
            row.addView(TextView(this).apply {
                text = "${indexInList + 1}"
                textSize = 13f
                setTextColor(if (isCurrent) accent else dim)
                typeface = YtmFonts.uiSemiBold(context)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
            })
        } else {
            val thumb = ImageView(this).apply {
                val sz = dp(if (compact) 44 else 46)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(11) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(if (light) Color.rgb(225, 222, 232) else Color.rgb(34, 30, 42))
            }
            clipRounded(thumb, 5f)
            player.imageCache.loadInto(thumb, track.highResThumbUrl, entry?.coverPath, 140)
            row.addView(thumb)
        }

        // Title + Explicit Badge + Subtitle + Offline Metadata Tags
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(TextView(this).apply {
            text = track.title
            textSize = if (compact) 13.5f else 14f
            setTextColor(if (isCurrent) accent else ink)
            typeface = YtmFonts.uiSemiBold(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                weight = 0f
            }
        })
        if (track.explicit) {
            titleLine.addView(TextView(this).apply {
                text = "E"
                textSize = 9f
                setTextColor(ink)
                typeface = YtmFonts.uiBold(context)
                gravity = Gravity.CENTER
                background = roundedDrawable(if (light) Color.argb(30, 0, 0, 0) else Color.argb(50, 255, 255, 255), 3f)
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginStart = dp(6) }
            })
        }
        textCol.addView(titleLine)

        val subLineText = buildString {
            append(track.subtitleLine)
            if (entry != null && !compact) {
                append("  •  M4A")
                if (entry.coverPath.isNotBlank()) append(" + Portada")
                if (entry.hasLyrics) append(if (entry.lyricsSynced) " + Letra LRC" else " + Letra")
            }
        }
        textCol.addView(TextView(this).apply {
            text = subLineText
            textSize = 12f
            setTextColor(dim)
            typeface = YtmFonts.uiRegular(context)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(textCol)

        // Duration (on full rows)
        if (!compact && track.durationSec > 0) {
            row.addView(TextView(this).apply {
                text = fmtMs(track.durationSec * 1000)
                textSize = 12f
                setTextColor(dim)
                typeface = YtmFonts.uiRegular(context)
                setPadding(dp(8), 0, dp(8), 0)
            })
        }

        // Instant 1-Tap Download / Progress / Offline Check Button!
        val dlBtn = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(34))
            gravity = Gravity.CENTER
            when {
                downloadingPct != null -> {
                    text = "${downloadingPct}%"
                    textSize = 10.5f
                    typeface = YtmFonts.uiBold(context)
                    setTextColor(accent)
                }
                downloaded -> {
                    text = YtmFonts.Icon.CHECK
                    textSize = 14.5f
                    typeface = YtmFonts.lucide(context)
                    setTextColor(Color.rgb(46, 204, 113))
                }
                else -> {
                    text = YtmFonts.Icon.DOWNLOAD
                    textSize = 14.5f
                    typeface = YtmFonts.lucide(context)
                    setTextColor(dim)
                }
            }
            setOnClickListener {
                handleDownloadClick(track, listId, listTitle)
            }
        }
        row.addView(dlBtn)

        // Context Menu `⋮`
        val menuBtn = TextView(this).apply {
            text = YtmFonts.Icon.ELLIPSIS_VERTICAL
            typeface = YtmFonts.lucide(context)
            textSize = 14.5f
            setTextColor(dim)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(34))
            setOnClickListener { showTrackContextMenu(track, listId, listTitle) }
        }
        row.addView(menuBtn)

        return row
    }

    private fun buildChipsRow(chips: List<YtmChip>, onChipClick: (YtmChip) -> Unit): HorizontalScrollView {
        val light = player.libraryStore.lightMode
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
                bottomMargin = dp(12)
            }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (chip in chips) {
            val bg = when {
                chip.selected && light -> Color.rgb(22, 20, 28)
                chip.selected -> Color.WHITE
                light -> Color.argb(18, 0, 0, 0)
                else -> Color.argb(32, 255, 255, 255)
            }
            val fg = when {
                chip.selected && light -> Color.WHITE
                chip.selected -> Color.rgb(16, 14, 20)
                else -> themeManager.textPrimary(light)
            }
            val tv = TextView(this).apply {
                text = chip.title
                textSize = 12.5f
                typeface = if (chip.selected) YtmFonts.uiBold(context) else YtmFonts.uiMedium(context)
                setTextColor(fg)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = roundedDrawable(bg, 8f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener { onChipClick(chip) }
            }
            row.addView(tv)
        }
        scroll.addView(row)
        return scroll
    }

    private fun buildMoodGrid(moods: List<YtmMood>): LinearLayout {
        val light = player.libraryStore.lightMode
        val ink = themeManager.textPrimary(light)
        val cols = 4
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        var row: LinearLayout? = null
        for ((idx, mood) in moods.withIndex()) {
            if (idx % cols == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                }
                grid.addView(row)
            }
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedDrawable(
                    if (light) Color.argb(20, 0, 0, 0) else Color.argb(34, 255, 255, 255),
                    8f
                )
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    marginEnd = dp(8)
                }
                addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(6), ViewGroup.LayoutParams.MATCH_PARENT)
                    background = roundedDrawable(mood.stripeColor or -0x1000000, 4f)
                })
                addView(TextView(context).apply {
                    text = mood.title
                    textSize = 13f
                    setTextColor(ink)
                    typeface = YtmFonts.uiSemiBold(context)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(10), 0, dp(8), 0)
                })
                setOnClickListener {
                    navigateTo(NavRoute.MoodCategory(mood.title, mood.params))
                }
            }
            row?.addView(pill)
        }
        return grid
    }

    private fun addSectionTitle(container: LinearLayout, title: String, strapline: String?) {
        val light = player.libraryStore.lightMode
        if (!strapline.isNullOrBlank()) {
            container.addView(TextView(this).apply {
                text = strapline.uppercase(Locale.getDefault())
                textSize = 11f
                setTextColor(themeManager.textDim(light))
                typeface = YtmFonts.uiSemiBold(context)
                setPadding(0, dp(10), 0, dp(1))
            })
        }
        container.addView(TextView(this).apply {
            text = title
            textSize = 20f
            setTextColor(themeManager.textPrimary(light))
            typeface = YtmFonts.uiBold(context)
            setPadding(0, dp(if (strapline.isNullOrBlank()) 10 else 2), 0, dp(10))
        })
    }

    private fun addEmptyNotice(container: LinearLayout, message: String) {
        val light = player.libraryStore.lightMode
        container.addView(TextView(this).apply {
            text = message
            textSize = 14f
            setTextColor(themeManager.textDim(light))
            typeface = YtmFonts.uiRegular(context)
            setPadding(dp(8), dp(24), dp(8), dp(24))
        })
    }

    private fun renderOfflineFallbackBanner(textMsg: String) {
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedDrawable(Color.argb(46, 255, 165, 0), 10f, Color.argb(90, 255, 180, 40))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
            addView(TextView(context).apply {
                text = "⚡ $textMsg"
                textSize = 13f
                setTextColor(themeManager.textPrimary(player.libraryStore.lightMode))
                typeface = YtmFonts.uiSemiBold(context)
            })
        }
        b.pageContentContainer.addView(banner)
    }

    // ------------------------------------------------------------------ Card, Context Menu & Dialogs

    private fun handleCardClick(card: YtmCard) {
        when (card.kind) {
            CardKind.SONG -> card.track?.let { player.playSingleWithRadio(it) }
            CardKind.ALBUM -> navigateTo(NavRoute.CollectionPage(card.id, isAlbum = true))
            CardKind.PLAYLIST -> navigateTo(NavRoute.CollectionPage(card.id, isAlbum = false))
            CardKind.ARTIST -> navigateTo(NavRoute.ArtistPage(card.id))
        }
    }

    private fun handleDownloadClick(track: YtmTrack, listId: String? = null, listTitle: String? = null) {
        val dm = player.downloadManager
        if (dm.isDownloading(track.id)) {
            Toast.makeText(this, "Descargando ${track.title} (${dm.getProgress(track.id)}%)…", Toast.LENGTH_SHORT).show()
            return
        }
        if (dm.isDownloaded(track.id)) {
            val entry = dm.getEntry(track.id)
            val detail = buildString {
                append("Audio M4A guardado")
                if (entry?.coverPath?.isNotBlank() == true) append(" + Portada HD")
                if (entry?.hasLyrics == true) append(" + Letra LRC")
            }
            AlertDialog.Builder(this)
                .setTitle(track.title)
                .setMessage("$detail\n\n¿Deseas eliminar la copia offline de esta canción?")
                .setPositiveButton("Eliminar descarga") { _, _ ->
                    dm.deleteDownload(track.id)
                    Toast.makeText(this, "Descarga eliminada", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Conservar", null)
                .show()
        } else {
            dm.enqueueTrack(track, listId, listTitle)
            Toast.makeText(this, "Descargando '${track.title}' (Audio + Portada + Letra)…", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTrackContextMenu(track: YtmTrack, listId: String? = null, listTitle: String? = null) {
        val dm = player.downloadManager
        val isDl = dm.isDownloaded(track.id)
        val isLiked = player.libraryStore.isLiked(track.id)

        val options = mutableListOf<Pair<String, () -> Unit>>()
        options.add("▶ Reproducir radio de la canción" to { player.playSingleWithRadio(track) })
        options.add("⏭ Reproducir a continuación (Play next)" to {
            player.playNextInQueue(track)
            Toast.makeText(this, "Se reproducirá a continuación", Toast.LENGTH_SHORT).show()
        })
        options.add("➕ Agregar a la cola (Add to queue)" to {
            player.addToQueue(track)
            Toast.makeText(this, "Agregada a la cola", Toast.LENGTH_SHORT).show()
        })
        options.add((if (isLiked) "💔 Quitar de Me gusta" else "♡ Guardar en Me gusta") to {
            player.libraryStore.toggleLike(track)
            updateLikeAndDownloadButtons(player.currentTrack)
            if (currentRoute is NavRoute.Library) renderCurrentRouteCachedOrReload()
        })
        options.add((if (isDl) "🗑 Eliminar descarga offline" else "⬇ Descargar offline (Audio M4A + Portada + Letra)") to {
            if (isDl) dm.deleteDownload(track.id) else dm.enqueueTrack(track, listId, listTitle)
        })
        if (!track.albumId.isNullOrBlank()) {
            options.add("💿 Ir al álbum (${track.album ?: "Álbum"})" to {
                closeNowPlayingIfOpen()
                navigateTo(NavRoute.CollectionPage(track.albumId, isAlbum = true))
            })
        }
        if (!track.artistId.isNullOrBlank()) {
            options.add("🎤 Ir al artista (${track.artist})" to {
                closeNowPlayingIfOpen()
                navigateTo(NavRoute.ArtistPage(track.artistId))
            })
        }

        AlertDialog.Builder(this)
            .setTitle("${track.title} — ${track.artist}")
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second.invoke()
            }
            .show()
    }

    private fun showImportPlaylistDialog() {
        val input = EditText(this).apply {
            hint = "Pega el link o ID (ej. PL... o https://music.youtube.com/playlist?list=...)"
            setSingleLine()
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle("Importar Playlist sin iniciar sesión")
            .setMessage("Comparte cualquier playlist de tu cuenta como 'No listada' o 'Pública' y pega aquí su link o ID para guardarla y descargarla en el carro con riesgo CERO para tu cuenta de Google:")
            .setView(input)
            .setPositiveButton("Abrir Playlist") { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                val parsed = player.innerTube.extractDirectTarget(raw)
                if (parsed != null) {
                    closeNowPlayingIfOpen()
                    navigateTo(NavRoute.CollectionPage(parsed.second, isAlbum = parsed.first == CardKind.ALBUM))
                } else if (raw.isNotBlank()) {
                    closeNowPlayingIfOpen()
                    navigateTo(NavRoute.CollectionPage(raw.removePrefix("VL"), isAlbum = false))
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun refreshSidebarSavedLists() {
        b.sidebarSavedList.removeAllViews()
        val light = player.libraryStore.lightMode
        val dim = themeManager.textDim(light)
        for (card in player.libraryStore.getSavedCollections()) {
            val item = TextView(this).apply {
                text = "• ${card.title}"
                textSize = 12.5f
                setTextColor(dim)
                typeface = YtmFonts.uiRegular(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10), dp(7), dp(8), dp(7))
                setOnClickListener {
                    closeNowPlayingIfOpen()
                    handleCardClick(card)
                }
            }
            b.sidebarSavedList.addView(item)
        }
    }

    // ------------------------------------------------------------------ Now Playing Sheet & Tabs

    private fun setNowPlayingOpen(open: Boolean) {
        if (nowPlayingOpen == open) return
        nowPlayingOpen = open
        val lucide = YtmFonts.lucide(this)
        b.btnExpandNowPlaying.text = if (open) YtmFonts.Icon.CHEVRON_DOWN else YtmFonts.Icon.CHEVRON_UP
        b.btnExpandNowPlaying.typeface = lucide

        if (open) {
            b.nowPlayingSheet.visibility = View.VISIBLE
            b.nowPlayingSheet.translationY = b.rootContainer.height.toFloat().coerceAtLeast(500f)
            b.nowPlayingSheet.animate()
                .translationY(0f)
                .setDuration(260L)
                .start()
            rebuildQueuePanel()
            rebuildRelatedPanel()
        } else {
            b.nowPlayingSheet.animate()
                .translationY(b.rootContainer.height.toFloat().coerceAtLeast(500f))
                .setDuration(220L)
                .withEndAction {
                    if (!nowPlayingOpen) b.nowPlayingSheet.visibility = View.GONE
                }
                .start()
        }
        applyActiveTheme()
    }

    private fun closeNowPlayingIfOpen() {
        if (nowPlayingOpen) setNowPlayingOpen(false)
    }

    private fun updateNpTabStyles() {
        val activeBg = roundedDrawable(Color.WHITE, 14f)
        val tabs = listOf(
            b.tabNpLyrics to (activeNpTab == NpTab.LYRICS),
            b.tabNpQueue to (activeNpTab == NpTab.QUEUE),
            b.tabNpRelated to (activeNpTab == NpTab.RELATED)
        )
        for ((tv, active) in tabs) {
            tv.background = if (active) activeBg else null
            tv.setTextColor(if (active) Color.rgb(16, 14, 22) else Color.argb(215, 242, 240, 245))
            tv.typeface = if (active) YtmFonts.uiBold(this) else YtmFonts.uiMedium(this)
        }
        b.karaokeLyricsView.visibility = if (activeNpTab == NpTab.LYRICS) View.VISIBLE else View.GONE
        b.npQueueScroll.visibility = if (activeNpTab == NpTab.QUEUE) View.VISIBLE else View.GONE
        b.npRelatedScroll.visibility = if (activeNpTab == NpTab.RELATED) View.VISIBLE else View.GONE
    }

    private fun rebuildQueuePanel() {
        b.npQueueContainer.removeAllViews()
        val q = player.queue
        val curIdx = player.currentIndex
        if (q.isEmpty()) return
        for ((idx, t) in q.withIndex()) {
            val isCur = idx == curIdx
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = if (isCur) roundedDrawable(Color.argb(48, 255, 255, 255), 10f) else null
                setOnClickListener { player.jumpToQueueIndex(idx) }
            }
            val thumb = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) }
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            clipRounded(thumb, 5f)
            val entry = player.downloadManager.getEntry(t.id)
            player.imageCache.loadInto(thumb, t.highResThumbUrl, entry?.coverPath, 120)
            row.addView(thumb)

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = if (isCur) "▶ ${t.title}" else t.title
                textSize = 13.5f
                setTextColor(Color.WHITE)
                typeface = if (isCur) YtmFonts.uiBold(context) else YtmFonts.uiSemiBold(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = t.artist
                textSize = 12f
                setTextColor(Color.argb(180, 240, 238, 246))
                typeface = YtmFonts.uiRegular(context)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(col)

            if (!isCur) {
                row.addView(TextView(this).apply {
                    text = YtmFonts.Icon.X
                    typeface = YtmFonts.lucide(context)
                    textSize = 13f
                    setTextColor(Color.argb(160, 240, 238, 246))
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                    setOnClickListener {
                        player.removeFromQueue(idx)
                    }
                })
            }
            b.npQueueContainer.addView(row)
        }
    }

    private fun rebuildRelatedPanel() {
        b.npRelatedContainer.removeAllViews()
        val rel = player.currentRelated
        if (rel.isEmpty()) {
            b.npRelatedContainer.addView(TextView(this).apply {
                text = if (player.isPlayingOfflineFile) "Reproduciendo en modo offline." else "Cargando canciones relacionadas…"
                textSize = 13.5f
                setTextColor(Color.argb(180, 240, 238, 246))
                setPadding(dp(12), dp(18), dp(12), dp(18))
            })
            return
        }
        for (shelf in rel) {
            b.npRelatedContainer.addView(TextView(this).apply {
                text = shelf.title
                textSize = 15f
                setTextColor(Color.WHITE)
                typeface = YtmFonts.uiBold(context)
                setPadding(dp(6), dp(10), dp(6), dp(6))
            })
            if (shelf.tracks.isNotEmpty()) {
                shelf.tracks.take(8).forEachIndexed { idx, tr ->
                    val r = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(8), dp(7), dp(8), dp(7))
                        setOnClickListener { player.playTrackList(shelf.tracks, idx) }
                    }
                    r.addView(TextView(this).apply {
                        text = "${tr.title}  •  ${tr.artist}"
                        textSize = 13f
                        setTextColor(Color.argb(235, 245, 243, 250))
                        typeface = YtmFonts.uiMedium(context)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    b.npRelatedContainer.addView(r)
                }
            }
        }
    }

    // ------------------------------------------------------------------ Player & Download Callbacks

    override fun onTrackChanged(
        track: YtmTrack?,
        cover: Bitmap?,
        palette: YtmImageCache.CoverPalette?,
        isOfflineFile: Boolean
    ) {
        if (track == null) return
        b.barSongTitle.text = track.title
        b.barSongSubtitle.text = buildString {
            if (isOfflineFile) append("✓ OFFLINE • ")
            append(track.subtitleLine)
        }
        b.barExplicitBadge.visibility = if (track.explicit) View.VISIBLE else View.GONE

        b.npSongTitle.text = track.title
        b.npSongArtist.text = track.subtitleLine
        b.npExplicitBadge.visibility = if (track.explicit) View.VISIBLE else View.GONE
        updateNpCodecBadge()

        if (cover != null) {
            b.barCoverThumb.setImageBitmap(cover)
        }
        b.npCoverView.setCover(cover)
        b.browseBackdropView.setArtwork(palette, cover)
        b.npBackdropView.setArtwork(palette, cover)

        if (player.currentLyrics == null && player.isBuffering) {
            b.karaokeLyricsView.setLoading()
        } else {
            b.karaokeLyricsView.setLyrics(player.currentLyrics)
        }

        updateLikeAndDownloadButtons(track)
        applyActiveTheme()
    }

    override fun onPlaybackStateChanged(isPlaying: Boolean, isBuffering: Boolean) {
        b.playerBufferingRing.visibility = if (isBuffering) View.VISIBLE else View.GONE
        b.iconPlayPause.visibility = if (isBuffering) View.INVISIBLE else View.VISIBLE
        b.iconPlayPause.text = if (isPlaying) YtmFonts.Icon.PAUSE else YtmFonts.Icon.PLAY
        // Optical centering: the Play triangle sits ~1.5dp left visually without a tiny horizontal nudge
        b.iconPlayPause.translationX = if (isPlaying) 0f else (1.5f * resources.displayMetrics.density)

        b.browseBackdropView.setPlaying(isPlaying)
        b.npBackdropView.setPlaying(isPlaying)
        b.npCoverView.setPlaying(isPlaying)
        b.karaokeLyricsView.updatePlayback(player.currentPositionMs(), isPlaying)
    }

    override fun onQueueChanged(queue: List<YtmTrack>, currentIndex: Int) {
        if (nowPlayingOpen && activeNpTab == NpTab.QUEUE) {
            rebuildQueuePanel()
        }
    }

    override fun onLyricsLoaded(videoId: String, lyrics: YtmLyrics?) {
        if (player.currentTrack?.id == videoId) {
            b.karaokeLyricsView.setLyrics(lyrics)
        }
    }

    override fun onRelatedLoaded(videoId: String, shelves: List<YtmShelf>) {
        if (player.currentTrack?.id == videoId && nowPlayingOpen && activeNpTab == NpTab.RELATED) {
            rebuildRelatedPanel()
        }
    }

    override fun onPlayerError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onDownloadStateChanged() {
        refreshDownloadBadges()
        updateLikeAndDownloadButtons(player.currentTrack)
        if (currentRoute is NavRoute.Library || currentRoute is NavRoute.CollectionPage || currentRoute is NavRoute.Search) {
            // Refresh visible download statuses smoothly when a download finishes or starts
            if (player.downloadManager.activeDownloadCount() == 0) {
                renderCurrentRouteCachedOrReload()
            }
        }
    }

    override fun onTrackDownloaded(entry: DownloadedEntry) {
        val lrcNote = if (entry.hasLyrics) " + Letra LRC" else ""
        Toast.makeText(
            this,
            "✓ Guardada offline: ${entry.track.title} (M4A + Portada$lrcNote)",
            Toast.LENGTH_SHORT
        ).show()
        refreshDownloadBadges()
        renderCurrentRouteCachedOrReload()
    }

    override fun onDownloadError(track: YtmTrack, message: String) {
        Toast.makeText(this, "Error descargando ${track.title}: $message", Toast.LENGTH_LONG).show()
        refreshDownloadBadges()
    }

    // ------------------------------------------------------------------ Helpers

    private fun updateNpCodecBadge() {
        val store = player.libraryStore
        val eqTag = if (store.eqEnabled) " • EQ: ${store.eqPresetName}" else ""
        b.npSourceBadge.text = "${player.currentCodecBadge}$eqTag"
    }

    private fun refreshDownloadBadges() {
        val dm = player.downloadManager
        val totalSaved = dm.getAllDownloads().size
        val activeCnt = dm.activeDownloadCount()

        if (totalSaved > 0 && !player.libraryStore.sidebarCollapsed) {
            b.badgeDownloadsCount.visibility = View.VISIBLE
            b.badgeDownloadsCount.text = totalSaved.toString()
            b.badgeDownloadsCount.background = roundedDrawable(Color.argb(55, 46, 204, 113), 10f)
        } else {
            b.badgeDownloadsCount.visibility = View.GONE
        }

        if (activeCnt > 0) {
            b.pillActiveDownload.visibility = View.VISIBLE
            b.pillActiveDownload.text = "⬇ Descargando $activeCnt…"
            b.pillActiveDownload.background = roundedDrawable(Color.rgb(225, 42, 68), 15f)
        } else {
            b.pillActiveDownload.visibility = View.GONE
        }
    }

    private fun updateLikeAndDownloadButtons(track: YtmTrack?) {
        val light = player.libraryStore.lightMode && !nowPlayingOpen
        val dim = themeManager.textDim(light)
        if (track == null) {
            b.btnBarLike.setTextColor(dim)
            b.btnBarDownload.setTextColor(dim)
            return
        }
        val liked = player.libraryStore.isLiked(track.id)
        b.btnBarLike.setTextColor(if (liked) Color.rgb(255, 58, 84) else dim)

        val dm = player.downloadManager
        val downloaded = dm.isDownloaded(track.id)
        val downloading = dm.isDownloading(track.id)
        val glyph = if (downloaded) YtmFonts.Icon.CHECK else YtmFonts.Icon.DOWNLOAD
        val col = when {
            downloaded -> Color.rgb(46, 204, 113)
            downloading -> Color.rgb(255, 196, 46)
            else -> dim
        }
        b.btnBarDownload.text = glyph
        b.btnBarDownload.setTextColor(col)
        b.btnNpDownload.text = glyph
        b.btnNpDownload.setTextColor(if (downloaded) Color.rgb(46, 204, 113) else Color.WHITE)
    }

    private fun updateTransportToggles(accent: Int, dim: Int) {
        b.btnShuffle.setTextColor(if (player.shuffleEnabled) accent else dim)
        when (player.repeatMode) {
            YtmPlayerController.RepeatMode.OFF -> {
                b.btnRepeat.text = YtmFonts.Icon.REPEAT
                b.btnRepeat.setTextColor(dim)
            }
            YtmPlayerController.RepeatMode.ALL -> {
                b.btnRepeat.text = YtmFonts.Icon.REPEAT
                b.btnRepeat.setTextColor(accent)
            }
            YtmPlayerController.RepeatMode.ONE -> {
                b.btnRepeat.text = YtmFonts.Icon.REPEAT_1
                b.btnRepeat.setTextColor(accent)
            }
        }
    }

    private fun updateProgressUi() {
        val pos = player.currentPositionMs()
        val dur = player.durationMs()
        if (!userDraggingSeek) {
            val permille = if (dur > 0) ((pos.toLong() * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
            b.playerSeekBar.progress = permille
            b.txtTimeProgress.text = "${fmtMs(pos)} / ${fmtMs(dur)}"
        }
        if (nowPlayingOpen && activeNpTab == NpTab.LYRICS) {
            b.karaokeLyricsView.updatePlayback(pos, player.isPlaying)
        }
    }

    private fun setPageLoading(loading: Boolean) {
        b.pageLoadingSpinner.visibility = if (loading) View.VISIBLE else View.GONE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(b.editSearch.windowToken, 0)
    }

    private fun clipRounded(view: View, radiusDp: Float) {
        val px = radiusDp * resources.displayMetrics.density
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, px)
            }
        }
        view.clipToOutline = true
    }

    private fun roundedDrawable(fillColor: Int, radiusDp: Float, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radiusDp * resources.displayMetrics.density
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun circleDrawable(fillColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmtMs(ms: Int): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val m = totalSec / 60
        val s = totalSec % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    override fun onBackPressed() {
        when {
            nowPlayingOpen -> setNowPlayingOpen(false)
            backStack.isNotEmpty() -> navigateTo(backStack.removeLast(), pushToHistory = false)
            else -> super.onBackPressed()
        }
    }
}
