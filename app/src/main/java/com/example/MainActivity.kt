package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.AppDatabase
import com.example.data.ArticleRepository
import com.example.data.PreferencesRepository
import com.example.network.MediaGalleryDownloader
import com.example.network.UrlCleaner
import com.example.ui.HomeScreen
import com.example.ui.ImageSearchScreen
import com.example.ui.MainViewModel
import com.example.ui.MiniBrowserScreen
import com.example.ui.ReaderScreen
import com.example.ui.stringsFor
import com.example.ui.theme.CleanReadTheme
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object ImageSearchRoute

@Serializable
data object MiniBrowserRoute

@Serializable
data object ReaderRoute

class MainActivity : ComponentActivity() {
    private var incomingSharedUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incomingSharedUrl = extractIncomingUrl(intent)

        val database = AppDatabase.getInstance(applicationContext)
        val articleRepository = ArticleRepository(database.articleDao())
        val preferencesRepository = PreferencesRepository(applicationContext)
        val mediaGalleryDownloader = MediaGalleryDownloader(applicationContext)

        setContent {
            val viewModel: MainViewModel = viewModel(
                factory = MainViewModel.Factory(
                    articleRepository = articleRepository,
                    preferencesRepository = preferencesRepository,
                    mediaGalleryDownloader = mediaGalleryDownloader
                )
            )
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val strings = remember(preferences.language) { stringsFor(preferences.language) }

            val urlInput by viewModel.urlInput.collectAsStateWithLifecycle()
            val clipboardUrl by viewModel.clipboardUrl.collectAsStateWithLifecycle()
            val historyArticles by viewModel.historyArticles.collectAsStateWithLifecycle()
            val bookmarkedArticles by viewModel.bookmarkedArticles.collectAsStateWithLifecycle()
            val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()
            val readerState by viewModel.readerState.collectAsStateWithLifecycle()

            // ImageSearchMan state
            val imageSearchQuery by viewModel.imageSearchQuery.collectAsStateWithLifecycle()
            val selectedMediaFilter by viewModel.selectedMediaFilter.collectAsStateWithLifecycle()
            val selectedCategoryId by viewModel.selectedCategoryId.collectAsStateWithLifecycle()
            val imageSearchState by viewModel.imageSearchState.collectAsStateWithLifecycle()
            val recentImageQueries by viewModel.recentImageQueries.collectAsStateWithLifecycle()
            val downloadingIds by viewModel.downloadingIds.collectAsStateWithLifecycle()
            val downloadedHistory by viewModel.downloadedHistory.collectAsStateWithLifecycle()

            // Mini Browser state
            val browserCurrentUrl by viewModel.browserCurrentUrl.collectAsStateWithLifecycle()
            val browserProvider by viewModel.browserProvider.collectAsStateWithLifecycle()
            val browserPageImages by viewModel.browserPageImages.collectAsStateWithLifecycle()
            val isExtractingPageImages by viewModel.isExtractingPageImages.collectAsStateWithLifecycle()

            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = navBackStackEntry?.destination
            val isReaderActive = currentDestination?.hasRoute<ReaderRoute>() == true

            LaunchedEffect(incomingSharedUrl) {
                val url = incomingSharedUrl
                if (!url.isNullOrBlank()) {
                    incomingSharedUrl = null
                    viewModel.loadArticle(url)
                    navController.navigate(ReaderRoute) {
                        launchSingleTop = true
                    }
                }
            }

            CleanReadTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        if (!isReaderActive) {
                            NavigationBar(
                                windowInsets = WindowInsets.navigationBars,
                                containerColor = MaterialTheme.colorScheme.surface
                            ) {
                                val isHome = currentDestination?.hasRoute<HomeRoute>() == true
                                val isImageSearch = currentDestination?.hasRoute<ImageSearchRoute>() == true
                                val isBrowser = currentDestination?.hasRoute<MiniBrowserRoute>() == true

                                NavigationBarItem(
                                    selected = isHome,
                                    onClick = {
                                        navController.navigate(HomeRoute) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                            contentDescription = strings.navReader
                                        )
                                    },
                                    label = { Text(strings.navReader) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                    ),
                                    modifier = Modifier.testTag("nav_tab_reader")
                                )

                                NavigationBarItem(
                                    selected = isImageSearch,
                                    onClick = {
                                        navController.navigate(ImageSearchRoute) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Filled.ImageSearch,
                                            contentDescription = strings.navImageSearch
                                        )
                                    },
                                    label = { Text(strings.navImageSearch) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                    ),
                                    modifier = Modifier.testTag("nav_tab_image_search")
                                )

                                NavigationBarItem(
                                    selected = isBrowser,
                                    onClick = {
                                        navController.navigate(MiniBrowserRoute) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Filled.Public,
                                            contentDescription = strings.navBrowser
                                        )
                                    },
                                    label = { Text(strings.navBrowser) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                    ),
                                    modifier = Modifier.testTag("nav_tab_browser")
                                )
                            }
                        }
                    }
                ) { scaffoldPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = HomeRoute,
                        modifier = Modifier.padding(scaffoldPadding)
                    ) {
                        composable<HomeRoute> {
                            HomeScreen(
                                urlInput = urlInput,
                                clipboardUrl = clipboardUrl,
                                historyArticles = historyArticles,
                                bookmarkedArticles = bookmarkedArticles,
                                historyFilter = historyFilter,
                                preferences = preferences,
                                onUrlInputChanged = viewModel::onUrlInputChanged,
                                onCheckClipboard = viewModel::updateClipboardCandidate,
                                onReadUrl = { rawUrl ->
                                    viewModel.loadArticle(rawUrl)
                                    navController.navigate(ReaderRoute) {
                                        launchSingleTop = true
                                    }
                                },
                                onOpenCachedArticle = { article ->
                                    viewModel.openCachedArticle(article)
                                    navController.navigate(ReaderRoute) {
                                        launchSingleTop = true
                                    }
                                },
                                onToggleBookmark = viewModel::toggleBookmark,
                                onDeleteArticle = viewModel::deleteArticle,
                                onClearHistory = viewModel::clearHistory,
                                onSelectFilter = viewModel::setHistoryFilter,
                                onToggleLanguage = viewModel::toggleLanguage
                            )
                        }

                        composable<ImageSearchRoute> {
                            ImageSearchScreen(
                                query = imageSearchQuery,
                                selectedFilter = selectedMediaFilter,
                                selectedCategoryId = selectedCategoryId,
                                searchState = imageSearchState,
                                recentQueries = recentImageQueries,
                                downloadingIds = downloadingIds,
                                downloadedCount = downloadedHistory.size,
                                language = preferences.language,
                                onQueryChanged = viewModel::onImageSearchQueryChanged,
                                onSubmitSearch = { q -> viewModel.performImageSearch(q) },
                                onSelectFilter = viewModel::selectMediaFilter,
                                onSelectCategory = viewModel::selectCategoryPreset,
                                onDownloadItem = viewModel::downloadImageToGallery,
                                onSetWallpaper = viewModel::setItemAsWallpaper,
                                onOpenInMiniBrowser = { pageUrl ->
                                    viewModel.navigateBrowserInput(pageUrl, false)
                                    navController.navigate(MiniBrowserRoute) {
                                        popUpTo(navController.graph.findStartDestination().id) {
                                            saveState = true
                                        }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            )
                        }

                        composable<MiniBrowserRoute> {
                            MiniBrowserScreen(
                                currentUrl = browserCurrentUrl,
                                provider = browserProvider,
                                extractedImages = browserPageImages,
                                isExtractingImages = isExtractingPageImages,
                                downloadingIds = downloadingIds,
                                language = preferences.language,
                                onSelectProvider = viewModel::setBrowserProvider,
                                onNavigateInput = viewModel::navigateBrowserInput,
                                onPageUrlChanged = viewModel::onBrowserPageChanged,
                                onOpenInReaderMode = { targetUrl ->
                                    viewModel.loadArticle(targetUrl)
                                    navController.navigate(ReaderRoute) {
                                        launchSingleTop = true
                                    }
                                },
                                onExtractPageImages = { targetUrl ->
                                    viewModel.extractImagesFromCurrentBrowserPage(targetUrl)
                                },
                                onDownloadImageItem = viewModel::downloadImageToGallery,
                                onDownloadDirectImageUrl = viewModel::downloadDirectUrlToGallery
                            )
                        }

                        composable<ReaderRoute> {
                            ReaderScreen(
                                readerState = readerState,
                                preferences = preferences,
                                downloadingIds = downloadingIds,
                                onBack = { navController.popBackStack() },
                                onRefresh = { targetUrl ->
                                    viewModel.loadArticle(targetUrl, forceRefresh = true)
                                },
                                onToggleBookmark = viewModel::toggleBookmark,
                                onUpdateFontSize = viewModel::updateFontSize,
                                onUpdateLineHeight = viewModel::updateLineHeight,
                                onUpdateSurfaceTheme = viewModel::updateSurfaceTheme,
                                onUpdateFontStyle = viewModel::updateFontStyle,
                                onUpdateShowImages = viewModel::updateShowImages,
                                onDownloadImageItem = viewModel::downloadImageToGallery
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingUrl(intent)?.let { url ->
            incomingSharedUrl = url
        }
    }

    private fun extractIncomingUrl(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                UrlCleaner.extractFirstUrl(sharedText)
            }
            Intent.ACTION_VIEW -> {
                UrlCleaner.extractFirstUrl(intent.dataString)
            }
            else -> null
        }
    }
}
