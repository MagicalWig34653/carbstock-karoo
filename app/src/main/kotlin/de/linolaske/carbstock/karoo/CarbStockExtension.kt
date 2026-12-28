package de.linolaske.carbstock.karoo

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.MapEffect
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig

/** The Karoo extension: keeps the app alive during a ride, draws the data field and the map points. */
class CarbStockExtension : KarooExtension("carbstock", BuildConfig.VERSION_NAME) {
    private val app get() = application as App

    override val types: List<DataTypeImpl> by lazy { listOf(TestField(extension)) }

    override fun startMap(emitter: Emitter<MapEffect>) {
        app.map = emitter
        emitter.setCancellable { app.map = null }
    }
}

/** A field that is one big button. */
class TestField(extension: String) : DataTypeImpl(extension, "test") {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        if (!config.preview) (context.applicationContext as App).fieldShown(emitter)
        emitter.onNext(UpdateGraphicConfig(showHeader = false))
        emitter.updateView(fieldView(context, config.preview))
    }
}

fun fieldView(context: Context, preview: Boolean) = RemoteViews(context.packageName, R.layout.field).apply {
    if (!preview) setOnClickPendingIntent(R.id.field, PendingIntent.getActivity(
        context, 0,
        Intent(context, QuestionActivity::class.java).putExtra("source", Source.FIELD.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    ))
}
