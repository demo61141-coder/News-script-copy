package com.example.model

enum class ImageMediaFilter(
    val bnLabel: String,
    val enLabel: String,
    val bingFilterParam: String,
    val querySuffix: String
) {
    ALL("সব", "All", "", ""),
    PHOTO("ছবি", "Photos", "+filterui:photo-photo", ""),
    GIF("GIF অ্যানিমেশন", "Animated GIF", "+filterui:photo-animatedgif", "gif"),
    WALLPAPER("HD ওয়ালপেপার", "HD Wallpaper", "+filterui:imagesize-large", "hd wallpaper"),
    TRANSPARENT("স্বচ্ছ PNG", "Transparent PNG", "+filterui:photo-transparent", "transparent png"),
    CLIPART("ক্লিপআর্ট ও লোগো", "Clipart & Logo", "+filterui:photo-clipart", "clipart icon")
}

data class ImageCategoryPreset(
    val id: String,
    val bnLabel: String,
    val enLabel: String,
    val query: String,
    val defaultFilter: ImageMediaFilter = ImageMediaFilter.ALL
)

val DefaultImageCategoryPresets = listOf(
    ImageCategoryPreset("nature", "প্রকৃতি", "Nature", "beautiful nature landscape", ImageMediaFilter.ALL),
    ImageCategoryPreset("gif_fun", "মজার GIF", "Funny GIF", "funny reaction cat gif", ImageMediaFilter.GIF),
    ImageCategoryPreset("bangladesh", "বাংলাদেশ", "Bangladesh", "Bangladesh scenic beauty", ImageMediaFilter.ALL),
    ImageCategoryPreset("wallpaper", "4K ওয়ালপেপার", "4K Wallpaper", "abstract dark amoled wallpaper", ImageMediaFilter.WALLPAPER),
    ImageCategoryPreset("islamic", "ইসলামিক আর্ট", "Islamic Art", "islamic mosque architecture calligraphy", ImageMediaFilter.ALL),
    ImageCategoryPreset("tech", "প্রযুক্তি", "Technology", "futuristic technology aesthetic", ImageMediaFilter.ALL),
    ImageCategoryPreset("anime_gif", "অ্যানিমে GIF", "Anime GIF", "anime aesthetic loop gif", ImageMediaFilter.GIF),
    ImageCategoryPreset("png_sticker", "স্টিকার PNG", "Sticker PNG", "cute sticker illustration png", ImageMediaFilter.TRANSPARENT),
    ImageCategoryPreset("sports", "খেলাধুলা", "Sports", "football stadium action photography", ImageMediaFilter.PHOTO)
)

data class ImageSearchItem(
    val id: String,
    val title: String,
    val imageUrl: String,
    val thumbnailUrl: String,
    val sourcePageUrl: String,
    val sourceDomain: String,
    val width: Int = 0,
    val height: Int = 0,
    val isGif: Boolean = false,
    val formatLabel: String = "JPG"
) {
    val dimensionLabel: String?
        get() = if (width > 0 && height > 0) "${width}×${height}" else null
}
