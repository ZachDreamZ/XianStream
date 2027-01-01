package mihon.domain.extension.model

// Old private installs and stale repository indexes can outlive Android package visibility changes.
private val retiredPackages = setOf(
    "app.xianstream.extension.all.internetarchive",
    "app.xianstream.extension.all.jellyfinemby",
    "app.xianstream.extension.all.m3uplaylist",
    "app.xianstream.extension.all.peertubeanimation",
    "app.xianstream.extension.all.plexdonghua",
    "app.xianstream.extension.all.rssvideofeed",
    "app.xianstream.extension.all.webdavnas",
    "app.xianstream.extension.all.youtubedonghua",
)

fun isRetiredExtension(packageName: String): Boolean = packageName in retiredPackages
