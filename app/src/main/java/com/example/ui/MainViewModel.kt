package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ArticleRepository
import com.example.data.PreferencesRepository
import com.example.model.AppLanguage
import com.example.model.DefaultImageCategoryPresets
import com.example.model.ImageCategoryPreset
import com.example.model.ImageMediaFilter
import com.example.model.ImageSearchItem
import com.example.model.ParsedArticle
import com.example.model.ReaderFontStyle
import com.example.model.ReaderPreferences
import com.example.model.ReaderSurfaceTheme
import com.example.network.ImageSearchEngine
import com.example.network.MediaGalleryDownloader
import com.example.network.SavedMediaResult
import com.example.network.UrlCleaner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.net.URLEncoder

sealed interface ReaderUiState {
    data object Idle : ReaderUiState
    data class Loading(val targetUrl: String, val domain: String) : ReaderUiState
    data class Success(val article: ParsedArticle) : ReaderUiState
    data class Error(val targetUrl: String, val isInvalidUrl: Boolean, val detail: String) : ReaderUiState
}

sealed interface ImageSearchUiState {
    data object Idle : ImageSearchUiState
    data class Loading(val query: String, val filter: ImageMediaFilter) : ImageSearchUiState
    data class Success(
        val query: String,
        val filter: ImageMediaFilter,
        val items: List<ImageSearchItem>
    ) : ImageSearchUiState
    data class Error(val query: String, val message: String) : ImageSearchUiState
}

enum class HistoryFilter {
    RECENT,
    SAVED
}

enum class BrowserSearchProvider(
    val label: String,
    val webSearchTemplate: String,
    val imageSearchTemplate: String
) {
    GOOGLE(
        label = "Google",
        webSearchTemplate = "https://www.google.com/search?q=%s",
        imageSearchTemplate = "https://www.google.com/search?tbm=isch&q=%s"
    ),
    BING(
        label = "Bing",
        webSearchTemplate = "https://www.bing.com/search?q=%s",
        imageSearchTemplate = "https://www.bing.com/images/search?q=%s"
    ),
    DUCKDUCKGO(
        label = "DuckDuckGo",
        webSearchTemplate = "https://duckduckgo.com/?q=%s",
        imageSearchTemplate = "https://duckduckgo.com/?ia=images&iax=images&q=%s"
    )
}

class MainViewModel(
    private val articleRepository: ArticleRepository,
    private val preferencesRepository: PreferencesRepository,
    private val imageSearchEngine: ImageSearchEngine = ImageSearchEngine(),
    private val mediaGalleryDownloader: MediaGalleryDownloader
) : ViewModel() {

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _clipboardUrl = MutableStateFlow<String?>(null)
    val clipboardUrl: StateFlow<String?> = _clipboardUrl.asStateFlow()

    private val _readerState = MutableStateFlow<ReaderUiState>(ReaderUiState.Idle)
    val readerState: StateFlow<ReaderUiState> = _readerState.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilter.RECENT)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    // ImageSearchMan State
    private val _imageSearchQuery = MutableStateFlow("beautiful nature landscape")
    val imageSearchQuery: StateFlow<String> = _imageSearchQuery.asStateFlow()

    private val _selectedMediaFilter = MutableStateFlow(ImageMediaFilter.ALL)
    val selectedMediaFilter: StateFlow<ImageMediaFilter> = _selectedMediaFilter.asStateFlow()

    private val _selectedCategoryId = MutableStateFlow<String?>("nature")
    val selectedCategoryId: StateFlow<String?> = _selectedCategoryId.asStateFlow()

    private val _imageSearchState = MutableStateFlow<ImageSearchUiState>(ImageSearchUiState.Idle)
    val imageSearchState: StateFlow<ImageSearchUiState> = _imageSearchState.asStateFlow()

    private val _recentImageQueries = MutableStateFlow(
        listOf("প্রকৃতি", "Funny Cat GIF", "Bangladesh", "4K Wallpaper", "Islamic Art")
    )
    val recentImageQueries: StateFlow<List<String>> = _recentImageQueries.asStateFlow()

    private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

    private val _downloadedHistory = MutableStateFlow<List<SavedMediaResult>>(emptyList())
    val downloadedHistory: StateFlow<List<SavedMediaResult>> = _downloadedHistory.asStateFlow()

    // Mini Browser State
    private val _browserCurrentUrl = MutableStateFlow("https://www.google.com")
    val browserCurrentUrl: StateFlow<String> = _browserCurrentUrl.asStateFlow()

    private val _browserProvider = MutableStateFlow(BrowserSearchProvider.GOOGLE)
    val browserProvider: StateFlow<BrowserSearchProvider> = _browserProvider.asStateFlow()

    private val _browserPageImages = MutableStateFlow<List<ImageSearchItem>>(emptyList())
    val browserPageImages: StateFlow<List<ImageSearchItem>> = _browserPageImages.asStateFlow()

    private val _isExtractingPageImages = MutableStateFlow(false)
    val isExtractingPageImages: StateFlow<Boolean> = _isExtractingPageImages.asStateFlow()

    val historyArticles: StateFlow<List<ParsedArticle>> = articleRepository.allArticles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarkedArticles: StateFlow<List<ParsedArticle>> = articleRepository.bookmarkedArticles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<ReaderPreferences> = preferencesRepository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReaderPreferences())

    init {
        // Perform initial default search so ImageSearchMan screen has vibrant images ready immediately
        val initialPreset = DefaultImageCategoryPresets.first()
        performImageSearch(initialPreset.query, initialPreset.defaultFilter, categoryId = initialPreset.id)
    }

    fun onUrlInputChanged(newValue: String) {
        _urlInput.value = newValue
    }

    fun updateClipboardCandidate(rawClipboardText: String?) {
        _clipboardUrl.value = UrlCleaner.extractFirstUrl(rawClipboardText)
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun loadArticle(rawUrl: String, forceRefresh: Boolean = false) {
        val extracted = UrlCleaner.extractFirstUrl(rawUrl)
        if (extracted == null) {
            _readerState.value = ReaderUiState.Error(
                targetUrl = rawUrl,
                isInvalidUrl = true,
                detail = "INVALID_URL"
            )
            return
        }

        val cleaned = UrlCleaner.stripTrackingParams(extracted)
        _urlInput.value = cleaned
        _readerState.value = ReaderUiState.Loading(
            targetUrl = cleaned,
            domain = UrlCleaner.extractDomain(cleaned)
        )

        viewModelScope.launch {
            val result = articleRepository.openOrFetchArticle(cleaned, forceRefresh = forceRefresh)
            result.fold(
                onSuccess = { article ->
                    _readerState.value = ReaderUiState.Success(article)
                },
                onFailure = { throwable ->
                    val invalid = throwable is IllegalArgumentException
                    _readerState.value = ReaderUiState.Error(
                        targetUrl = cleaned,
                        isInvalidUrl = invalid,
                        detail = throwable.message ?: "NETWORK_ERROR"
                    )
                }
            )
        }
    }

    fun openCachedArticle(article: ParsedArticle) {
        _readerState.value = ReaderUiState.Success(article)
    }

    fun toggleBookmark(article: ParsedArticle) {
        val nextValue = !article.isBookmarked
        viewModelScope.launch {
            articleRepository.toggleBookmark(article.cleanUrl, nextValue)
            val current = _readerState.value
            if (current is ReaderUiState.Success && current.article.cleanUrl == article.cleanUrl) {
                _readerState.value = ReaderUiState.Success(current.article.copy(isBookmarked = nextValue))
            }
        }
    }

    fun deleteArticle(cleanUrl: String) {
        viewModelScope.launch {
            articleRepository.deleteArticle(cleanUrl)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            articleRepository.clearHistory()
        }
    }

    // ImageSearchMan actions
    fun onImageSearchQueryChanged(newQuery: String) {
        _imageSearchQuery.value = newQuery
    }

    fun selectMediaFilter(filter: ImageMediaFilter) {
        _selectedMediaFilter.value = filter
        val activeQuery = _imageSearchQuery.value.trim().ifBlank { "beautiful nature" }
        performImageSearch(activeQuery, filter, categoryId = _selectedCategoryId.value)
    }

    fun selectCategoryPreset(preset: ImageCategoryPreset) {
        _selectedCategoryId.value = preset.id
        _imageSearchQuery.value = preset.query
        _selectedMediaFilter.value = preset.defaultFilter
        performImageSearch(preset.query, preset.defaultFilter, categoryId = preset.id)
    }

    fun performImageSearch(
        query: String = _imageSearchQuery.value,
        filter: ImageMediaFilter = _selectedMediaFilter.value,
        categoryId: String? = null
    ) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return

        _imageSearchQuery.value = trimmed
        _selectedMediaFilter.value = filter
        _selectedCategoryId.value = categoryId
        _imageSearchState.value = ImageSearchUiState.Loading(trimmed, filter)

        if (categoryId == null) {
            val currentRecent = _recentImageQueries.value.toMutableList()
            currentRecent.removeAll { it.equals(trimmed, ignoreCase = true) }
            currentRecent.add(0, trimmed)
            _recentImageQueries.value = currentRecent.take(10)
        }

        viewModelScope.launch {
            val result = imageSearchEngine.searchImages(trimmed, filter)
            result.fold(
                onSuccess = { items ->
                    _imageSearchState.value = ImageSearchUiState.Success(
                        query = trimmed,
                        filter = filter,
                        items = items
                    )
                },
                onFailure = { error ->
                    _imageSearchState.value = ImageSearchUiState.Error(
                        query = trimmed,
                        message = error.message ?: "SEARCH_ERROR"
                    )
                }
            )
        }
    }

    fun downloadImageToGallery(
        item: ImageSearchItem,
        onComplete: (Result<SavedMediaResult>) -> Unit
    ) {
        if (_downloadingIds.value.contains(item.id)) return
        _downloadingIds.value = _downloadingIds.value + item.id

        viewModelScope.launch {
            val result = mediaGalleryDownloader.downloadToGallery(
                imageUrl = item.imageUrl,
                title = item.title,
                refererUrl = item.sourcePageUrl,
                forceGif = item.isGif
            )
            // Fallback to thumbnailUrl if full-res URL returned an error
            val finalResult = if (result.isFailure && item.thumbnailUrl != item.imageUrl) {
                mediaGalleryDownloader.downloadToGallery(
                    imageUrl = item.thumbnailUrl,
                    title = item.title,
                    refererUrl = item.sourcePageUrl,
                    forceGif = item.isGif
                )
            } else {
                result
            }

            _downloadingIds.value = _downloadingIds.value - item.id
            finalResult.onSuccess { saved ->
                _downloadedHistory.value = listOf(saved) + _downloadedHistory.value
            }
            onComplete(finalResult)
        }
    }

    fun downloadDirectUrlToGallery(
        imageUrl: String,
        refererUrl: String?,
        onComplete: (Result<SavedMediaResult>) -> Unit
    ) {
        val tempItem = ImageSearchItem(
            id = imageUrl.hashCode().toString(),
            title = UrlCleaner.extractDomain(refererUrl ?: imageUrl),
            imageUrl = imageUrl,
            thumbnailUrl = imageUrl,
            sourcePageUrl = refererUrl ?: imageUrl,
            sourceDomain = UrlCleaner.extractDomain(refererUrl ?: imageUrl),
            isGif = imageUrl.contains(".gif", ignoreCase = true)
        )
        downloadImageToGallery(tempItem, onComplete)
    }

    fun setItemAsWallpaper(
        item: ImageSearchItem,
        onComplete: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch {
            val res = mediaGalleryDownloader.setAsWallpaper(item.imageUrl, item.sourcePageUrl)
            onComplete(res)
        }
    }

    // Mini Browser actions
    fun setBrowserProvider(provider: BrowserSearchProvider) {
        _browserProvider.value = provider
    }

    fun navigateBrowserInput(rawInput: String, imageMode: Boolean = false) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return

        val extractedUrl = UrlCleaner.extractFirstUrl(trimmed)
        val targetUrl = if (extractedUrl != null && !trimmed.contains(" ")) {
            extractedUrl
        } else {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val template = if (imageMode) {
                _browserProvider.value.imageSearchTemplate
            } else {
                _browserProvider.value.webSearchTemplate
            }
            String.format(template, encoded)
        }
        _browserCurrentUrl.value = targetUrl
    }

    fun onBrowserPageChanged(newUrl: String) {
        if (newUrl.startsWith("http")) {
            _browserCurrentUrl.value = newUrl
        }
    }

    fun extractImagesFromCurrentBrowserPage(
        targetUrl: String = _browserCurrentUrl.value,
        onDone: (List<ImageSearchItem>) -> Unit = {}
    ) {
        if (!targetUrl.startsWith("http")) return
        _isExtractingPageImages.value = true
        viewModelScope.launch {
            val result = imageSearchEngine.extractImagesFromWebPage(targetUrl)
            _isExtractingPageImages.value = false
            val items = result.getOrDefault(emptyList())
            _browserPageImages.value = items
            onDone(items)
        }
    }

    // Reader appearance actions
    fun updateFontSize(sizeSp: Int) {
        viewModelScope.launch { preferencesRepository.updateFontSize(sizeSp) }
    }

    fun updateLineHeight(multiplier: Float) {
        viewModelScope.launch { preferencesRepository.updateLineHeight(multiplier) }
    }

    fun updateSurfaceTheme(theme: ReaderSurfaceTheme) {
        viewModelScope.launch { preferencesRepository.updateSurfaceTheme(theme) }
    }

    fun updateFontStyle(style: ReaderFontStyle) {
        viewModelScope.launch { preferencesRepository.updateFontStyle(style) }
    }

    fun updateShowImages(show: Boolean) {
        viewModelScope.launch { preferencesRepository.updateShowImages(show) }
    }

    fun toggleLanguage() {
        val next = if (preferences.value.language == AppLanguage.BENGALI) {
            AppLanguage.ENGLISH
        } else {
            AppLanguage.BENGALI
        }
        viewModelScope.launch { preferencesRepository.updateLanguage(next) }
    }

    class Factory(
        private val articleRepository: ArticleRepository,
        private val preferencesRepository: PreferencesRepository,
        private val mediaGalleryDownloader: MediaGalleryDownloader
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(
                articleRepository = articleRepository,
                preferencesRepository = preferencesRepository,
                mediaGalleryDownloader = mediaGalleryDownloader
            ) as T
        }
    }

    companion object {
        const val SAMPLE_ITTEFAQ_URL =
            "https://www.ittefaq.com.bd/821351?fbclid=IwZXh0bgNhZW0CMTEAcGRvZgNzcnRjBmFwcF9pZA8yNzUyNTQ2OTI1OTgyNzkAAR-jz2sp1vfFavCdiUFbCcyjoIR5cPV4QaW5DMFfDHRAOnFi2o8eDSL7wiX0Aw_aem_Jb3fG43fJ0Uqdu6dHSrQCA"
    }
}
