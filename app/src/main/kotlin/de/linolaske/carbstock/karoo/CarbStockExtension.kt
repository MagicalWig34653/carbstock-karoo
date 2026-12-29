package de.linolaske.carbstock.karoo

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import carbstock.core.Field
import carbstock.core.FieldContent
import carbstock.core.content
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.MapEffect
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.ViewConfig

/** The Karoo extension: keeps the app alive during a ride, draws the six data fields and the map points. */
class CarbStockExtension : KarooExtension("carbstock", BuildConfig.VERSION_NAME) {
    private val app get() = application as App

    override val types: List<DataTypeImpl> by lazy { Field.entries.map { FieldType(extension, it) } }

    override fun startMap(emitter: Emitter<MapEffect>) {
        app.map = emitter
        emitter.setCancellable { app.map = null }
    }
}

class FieldType(extension: String, private val field: Field) : DataTypeImpl(extension, field.typeId) {
    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val app = context.applicationContext as App
        val (width, height) = config.viewSize
        emitter.onNext(UpdateGraphicConfig(showHeader = false))
        if (config.preview) {
            emitter.updateView(fieldView(context, content(field, app.fuel.board), width, height, preview = true))
            return
        }
        val shown = app.fuel.show(field, width, height) { emitter.updateView(fieldView(context, it, width, height)) }
        app.log("Feld angemeldet")
        emitter.setCancellable {
            app.fuel.hide(shown)
            app.fieldRemoved()
        }
    }
}

private const val CONFIRM = "de.linolaske.carbstock.karoo.CONFIRM"
private const val LATER = "de.linolaske.carbstock.karoo.LATER"

/** A picture of the field and, over it, what can be tapped. Buttons exist only on a large field with an open item. */
fun fieldView(context: Context, content: FieldContent, width: Int, height: Int, preview: Boolean = false) =
    RemoteViews(context.packageName, R.layout.field).apply {
        setImageViewBitmap(R.id.picture, drawField(context, content, width, height).bitmap)
        setContentDescription(R.id.picture, content.spoken)
        val buttons = !preview && content.confirm != null && isLarge(width, height)
        setViewVisibility(R.id.buttons, if (buttons) View.VISIBLE else View.GONE)
        if (preview) return@apply
        setContentDescription(R.id.open, "Bestätigen und tauschen öffnen")
        setOnClickPendingIntent(R.id.open, PendingIntent.getActivity(context, content.field.ordinal,
            Intent(context, RideActivity::class.java).putExtra("field", content.field.name)
                .setData(Uri.parse("carbstock:${content.field.name}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        if (!buttons) return@apply
        for ((id, action) in listOf(R.id.later to LATER, R.id.confirm to CONFIRM)) setOnClickPendingIntent(id,
            PendingIntent.getBroadcast(context, 0, Intent(context, FieldButtons::class.java).setAction(action)
                .setData(Uri.parse("carbstock:${content.itemId}")),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        setContentDescription(R.id.later, "Später")
        setContentDescription(R.id.confirm, content.confirm)
    }

/** The two buttons of a large field. */
class FieldButtons : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val item = intent.data?.schemeSpecificPart ?: return
        val fuel = (context.applicationContext as App).fuel
        fuel.act { ride ->
            // a button of an old picture must not count the item twice
            if (ride.open().none { it.item.id == item }) return@act
            if (intent.action == LATER) ride.postpone(item) else ride.confirm(item)
        }
    }
}
