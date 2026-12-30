package eu.kanade.tachiyomi.ui.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.player.DonghuaPlayerActivity
import eu.kanade.tachiyomi.ui.player.DonghuaPlayerViewModel

/**
 * Compatibility entry point for callers that still target the old reader activity.
 * Playback now happens in [DonghuaPlayerActivity].
 */
class ReaderActivity : BaseActivity() {

    companion object {
        fun newIntent(context: Context, mangaId: Long?, chapterId: Long?): Intent {
            return DonghuaPlayerActivity.newIntent(context, mangaId, chapterId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mangaId = intent.getLongExtra(DonghuaPlayerViewModel.EXTRA_MANGA_ID, -1L).takeIf { it > 0L }
        val chapterId = intent.getLongExtra(DonghuaPlayerViewModel.EXTRA_CHAPTER_ID, -1L).takeIf { it > 0L }
        startActivity(DonghuaPlayerActivity.newIntent(this, mangaId, chapterId))
        finish()
    }
}
