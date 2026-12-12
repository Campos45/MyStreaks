package pt.ipt.mystreaks.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import kotlinx.coroutines.runBlocking
import pt.ipt.mystreaks.R
import pt.ipt.mystreaks.data.AppDatabase
import pt.ipt.mystreaks.data.model.Streak

class StreakWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return StreakWidgetFactory(this.applicationContext)
    }
}

class StreakWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var streaks: List<Streak> = emptyList()
    private val dao = AppDatabase.getDatabase(context).streakDao()

    override fun onCreate() {}

    // O Android chama isto para atualizar a lista do widget
    override fun onDataSetChanged() {
        runBlocking {
            streaks = runCatching {
                dao.getActiveStreaksList().map { it.toDynamicStreak() }
            }.getOrDefault(emptyList())
        }
    }

    override fun onDestroy() { streaks = emptyList() }
    override fun getCount(): Int = streaks.size
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = streaks.getOrNull(position)?.id?.toLong() ?: -1L
    override fun hasStableIds(): Boolean = true
    override fun getLoadingView(): RemoteViews? = null

    override fun getViewAt(position: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_streak_item)
        val streak = streaks.getOrNull(position) ?: return views

        views.setTextViewText(R.id.tvWidgetStreakName, streak.name)
        val icon = if (streak.isCompleted) "✅" else "🔥"
        views.setTextViewText(R.id.tvWidgetStreakCount, "$icon ${streak.count}")

        // Diz que se clicarmos neste item, ele deve disparar o Intent que abre a App
        views.setOnClickFillInIntent(R.id.widgetItemContainer, Intent())
        return views
    }
}