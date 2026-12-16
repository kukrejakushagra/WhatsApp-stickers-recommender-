package app.stickersearch.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.stickersearch.ui.kds.theme.Kds
import app.stickersearch.ui.kds.theme.KdsRadius
import app.stickersearch.R
import app.stickersearch.data.StickerRow
import app.stickersearch.share.StickerPacks
import app.stickersearch.ui.kds.ButtonSize
import app.stickersearch.ui.kds.ButtonVariant
import app.stickersearch.ui.kds.Glass
import app.stickersearch.ui.kds.KdsButton
import app.stickersearch.ui.kds.KdsDialog
import app.stickersearch.ui.kds.KdsIcon
import app.stickersearch.ui.kds.KdsSheet
import app.stickersearch.ui.kds.KdsTextField
import app.stickersearch.ui.kds.glass

/** Both WhatsApp apps are installed: which one should stickers go to? Asked once, remembered. */
@Composable
internal fun ChooseWhatsAppDialog(onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    val shape = RoundedCornerShape(KdsRadius.xl)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 360.dp).shadow(24.dp, shape).glass(Glass.FLOATING, shape)
                .border(1.dp, Kds.colors.border, shape).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Send with which app?", style = Kds.type.titleSm, color = Kds.colors.foreground)
            Text("Both WhatsApp and WhatsApp Business are installed. Your choice is remembered; you can change it in " +
                "Settings › WhatsApp packs.", style = Kds.type.body, color = Kds.colors.mutedForeground)
            KdsButton("WhatsApp", { onChoose(StickerPacks.WHATSAPP) }, variant = ButtonVariant.BRAND, block = true)
            KdsButton("WhatsApp Business", { onChoose(StickerPacks.WHATSAPP_BUSINESS) }, variant = ButtonVariant.OUTLINE, block = true)
            KdsButton("Cancel", onDismiss, variant = ButtonVariant.GHOST, block = true)
        }
    }
}

/** A dialog that asks for a name (new pack, rename). */
@Composable
internal fun NameDialog(
    title: String,
    description: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    val shape = RoundedCornerShape(KdsRadius.xl)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 360.dp).shadow(24.dp, shape).glass(Glass.FLOATING, shape)
                .border(1.dp, Kds.colors.border, shape).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = Kds.type.titleSm, color = Kds.colors.foreground)
            Text(description, style = Kds.type.body, color = Kds.colors.mutedForeground)
            KdsTextField("Pack name", name, { name = it.take(120) })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                KdsButton("Cancel", onDismiss, variant = ButtonVariant.OUTLINE)
                KdsButton(confirmLabel, { onConfirm(name) }, variant = ButtonVariant.BRAND, enabled = name.isNotBlank())
            }
        }
    }
}

/** One pack: its stickers (remove any), add it to WhatsApp, rename or delete it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PackSheet(info: PackInfo, state: UiState, actions: AppActions, onDismiss: () -> Unit) {
    val bySha = remember(state.stickers) { state.stickers.associateBy { it.sha256 } }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val p = info.pack
    KdsSheet(
        title = p.title,
        subtitle = "${info.count} of ${StickerPacks.MAX} · ${if (p.animated) "animated" else "static"} · " +
            if (info.added) "in WhatsApp" else "not in WhatsApp yet",
        onDismiss = onDismiss,
        footer = {
            when {
                info.count < StickerPacks.MIN -> Text("Add ${StickerPacks.MIN - info.count} more sticker${if (StickerPacks.MIN - info.count == 1) "" else "s"} (from a sticker's sheet or a search) before WhatsApp will take this pack.",
                    style = Kds.type.caption, color = Kds.colors.mutedForeground)
                !info.added -> KdsButton("Add to WhatsApp", { actions.addPackToWhatsApp(p) }, size = ButtonSize.LG, block = true,
                    icon = R.drawable.ic_kds_phone)
                else -> {
                    Text("Changes show up in WhatsApp's sticker picker; reopen the picker if they don't.",
                        style = Kds.type.caption, color = Kds.colors.mutedForeground)
                    KdsButton("Not in WhatsApp? Add it again", { actions.readdPack(p) }, variant = ButtonVariant.GHOST, size = ButtonSize.SM)
                }
            }
            if (p.custom) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KdsButton("Rename", { renaming = true }, variant = ButtonVariant.OUTLINE, size = ButtonSize.SM)
                    KdsButton("Delete pack", { deleting = true }, variant = ButtonVariant.GHOST, size = ButtonSize.SM, icon = R.drawable.ic_kds_trash)
                }
            }
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            info.stickers.forEach { sha ->
                val row = bySha[sha]
                Box(Modifier.size(76.dp)) {
                    Box(
                        Modifier.fillMaxSize().clip(RoundedCornerShape(KdsRadius.md)).background(Kds.colors.glassClear)
                            .border(1.dp, Kds.colors.glassBorder, RoundedCornerShape(KdsRadius.md)).padding(4.dp),
                    ) { Thumb(row?.thumbnailPath, Modifier.fillMaxSize()) }
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp)
                            .background(Kds.colors.mediaOverlay, CircleShape).clickable { actions.removeFromPack(p, sha) },
                        contentAlignment = Alignment.Center,
                    ) { KdsIcon(R.drawable.ic_kds_x, 12.dp, Color.White) }
                }
            }
        }
    }
    if (renaming) NameDialog("Rename pack", "WhatsApp shows the new name next time it reads the pack.", p.title, "Rename",
        onConfirm = { actions.renamePack(p, it); renaming = false }, onDismiss = { renaming = false })
    if (deleting) KdsDialog(
        title = "Delete “${p.title}”?",
        description = "The pack leaves WhatsApp's sticker picker. Your stickers themselves stay where they are.",
        confirmLabel = "Delete", destructive = true,
        onConfirm = { deleting = false; actions.deletePack(p); onDismiss() }, onDismiss = { deleting = false },
    )
}

@Composable
internal fun SelectButton(actions: AppActions) =
    KdsButton("Select", { actions.startSelecting(null) }, variant = ButtonVariant.OUTLINE, size = ButtonSize.SM, icon = R.drawable.ic_kds_check)

/** Floating glass bar while picking stickers for a pack. */
@Composable
internal fun SelectionBar(count: Int, onCancel: () -> Unit, onCreate: () -> Unit, modifier: Modifier) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(app.stickersearch.ui.kds.theme.KdsRadius.x2l)
    Column(
        modifier.fillMaxWidth().glass(Glass.FLOATING, shape, elevation = 12.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("%d of %d selected".format(count, StickerPacks.MAX),
            style = Kds.type.bodyStrong.copy(fontFeatureSettings = "tnum"), color = Kds.colors.foreground)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            KdsButton("Cancel", onCancel, variant = ButtonVariant.GHOST, size = ButtonSize.SM)
            Spacer(Modifier.weight(1f))
            KdsButton("Add to pack", onCreate, size = ButtonSize.SM, icon = R.drawable.ic_kds_folder, enabled = count > 0)
        }
    }
}


/**
 * "Add to pack": one tap adds the sticker to the pack used last (a new one when there's none, or it's
 * full) and opens WhatsApp's pack screen so WhatsApp takes the update. Packs are managed on the Packs
 * page. [showLabel] false gives the icon-only form for short screens.
 */
@Composable
internal fun AddToPackButton(
    sticker: StickerRow, state: UiState, defaultName: String, actions: AppActions,
    modifier: Modifier = Modifier, size: ButtonSize = ButtonSize.LG, showLabel: Boolean = true, enabled: Boolean = true,
) {
    val default = state.packs.firstOrNull { it.pack.custom && it.pack.animated == sticker.isAnimated && it.pack.id == state.defaultPacks[sticker.isAnimated] }
    val inDefault = default != null && sticker.sha256 in default.stickers
    val label = when {
        default == null || default.count >= StickerPacks.MAX && !inDefault -> "Add to pack"
        inDefault -> "In ${default.pack.title}"
        else -> "Add to ${default.pack.title}"
    }
    val add = { actions.addToPack(sticker, null, defaultName) }
    if (showLabel) {
        KdsButton(label, add, modifier = modifier, variant = ButtonVariant.OUTLINE, size = size,
            icon = if (inDefault) R.drawable.ic_kds_check else R.drawable.ic_kds_folder, enabled = enabled)
    } else {
        app.stickersearch.ui.kds.KdsIconButton(if (inDefault) R.drawable.ic_kds_check else R.drawable.ic_kds_folder, label, add)
    }
}

/**
 * Where the selected stickers go: one of your WhatsApp packs (only packs of the right kind, static or
 * animated, with room), or a new pack. WhatsApp only lets an app add to packs that app made, so packs
 * from other apps or WhatsApp's own can't be listed here.
 */
@Composable
internal fun ChoosePackSheet(state: UiState, rows: List<StickerRow>, onPick: (StickerPacks.Pack) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    val stat = rows.count { !it.isAnimated && !it.isLottie() }
    val anim = rows.count { it.isAnimated && !it.isLottie() }
    // The two packs Send in WhatsApp fills first, then the user's own.
    val mine = state.packs.sortedBy { it.pack.custom }
    app.stickersearch.ui.kds.KdsSheet(
        title = "Add ${rows.size} sticker${if (rows.size == 1) "" else "s"} to a WhatsApp pack",
        subtitle = when {
            stat > 0 && anim > 0 -> "$stat static, $anim animated. WhatsApp keeps the two in separate packs."
            anim > 0 -> "Animated stickers go into animated packs."
            else -> null
        },
        onDismiss = onDismiss,
    ) {
        KdsButton("New pack", onNew, icon = R.drawable.ic_kds_folder, block = true)
        Spacer(Modifier.height(14.dp))
        if (mine.isEmpty()) {
            Text("No packs yet. Make one, and it shows up here next time.", style = Kds.type.caption, color = Kds.colors.mutedForeground)
        } else {
            Text("YOUR PACKS", style = Kds.type.overline, color = Kds.colors.mutedForeground)
            Spacer(Modifier.height(8.dp))
            app.stickersearch.ui.kds.KdsSettingsGroup(null, mine.map { info ->
                {
                    val fits = if (info.pack.animated) anim else stat
                    val newOnes = rows.count { it.isAnimated == info.pack.animated && !it.isLottie() && it.sha256 !in info.stickers }
                    // The Send packs never fill up: they keep the latest ${StickerPacks.MAX} and let older ones go.
                    val room = if (info.pack.custom) StickerPacks.MAX - info.count else StickerPacks.MAX
                    val usable = newOnes > 0 && room > 0
                    app.stickersearch.ui.kds.KdsSettingsRow(
                        title = info.pack.title, icon = if (info.pack.animated) R.drawable.ic_kds_play else R.drawable.ic_kds_folder,
                        description = (if (info.pack.custom) "" else "Used by Send · keeps the latest ${StickerPacks.MAX} · ") +
                            "${info.count} of ${StickerPacks.MAX} · ${if (info.pack.animated) "animated" else "static"} · " +
                            (if (info.added) "in WhatsApp" else "not in WhatsApp yet") + " · " + when {
                                fits == 0 -> "none of yours fit"
                                newOnes == 0 -> "all already in it"
                                room <= 0 -> "full"
                                else -> "adds ${minOf(newOnes, room)}"
                            },
                        onClick = if (usable) ({ onPick(info.pack) }) else null,
                        trailing = { if (usable) app.stickersearch.ui.kds.KdsIcon(R.drawable.ic_kds_chev_r, 16.dp, Kds.colors.mutedForeground) },
                    )
                }
            })
        }
        Spacer(Modifier.height(12.dp))
    }
}
