package app.stickersearch.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import app.stickersearch.ui.kds.theme.Kds
import app.stickersearch.ui.kds.theme.KdsRadius
import app.stickersearch.R
import app.stickersearch.data.StickerRow
import app.stickersearch.share.StickerPacks
import app.stickersearch.ui.kds.BadgeTone
import app.stickersearch.ui.kds.ButtonSize
import app.stickersearch.ui.kds.ButtonVariant
import app.stickersearch.ui.kds.Glass
import app.stickersearch.ui.kds.KdsBadge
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
internal fun SelectionBar(count: Int, topLabel: String = "Top 30", onTop: () -> Unit, onCancel: () -> Unit, onCreate: () -> Unit, modifier: Modifier) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(app.stickersearch.ui.kds.theme.KdsRadius.x2l)
    Column(
        modifier.fillMaxWidth().glass(Glass.FLOATING, shape, elevation = 12.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("%d of %d selected".format(count, StickerPacks.MAX),
            style = Kds.type.bodyStrong.copy(fontFeatureSettings = "tnum"), color = Kds.colors.foreground)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            KdsButton(topLabel, onTop, variant = ButtonVariant.OUTLINE, size = ButtonSize.SM)
            KdsButton("Cancel", onCancel, variant = ButtonVariant.GHOST, size = ButtonSize.SM)
            Spacer(Modifier.weight(1f))
            KdsButton("Create pack", onCreate, size = ButtonSize.SM, icon = R.drawable.ic_kds_folder, enabled = count > 0)
        }
    }
}


/**
 * "Add to pack" as a split button: the main part adds to the last pack used (one tap, and the pack
 * goes into WhatsApp); the arrow opens a menu of the user's packs and "New pack". With no pack yet,
 * the main part opens the menu too. [showLabel] false gives the icon-only form for short screens.
 */
@Composable
internal fun AddToPackButton(
    sticker: StickerRow, state: UiState, defaultName: String, actions: AppActions,
    modifier: Modifier = Modifier, size: ButtonSize = ButtonSize.LG, showLabel: Boolean = true, enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val mine = state.packs.filter { it.pack.custom && it.pack.animated == sticker.isAnimated }
    val default = mine.firstOrNull { it.pack.id == state.defaultPacks[sticker.isAnimated] }
    val fg = Kds.colors.foreground
    Box(modifier) {
        Row(
            Modifier.height(size.height).alpha(if (enabled) 1f else 0.5f).clip(CircleShape).glass(Glass.CONTROL, CircleShape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.then(if (showLabel) Modifier.weight(1f, fill = false) else Modifier).height(size.height)
                    .clickable(enabled = enabled, role = Role.Button) {
                        if (default != null && sticker.sha256 !in default.stickers) actions.addToPack(sticker, default.pack, null) else open = true
                    }
                    .semantics { contentDescription = default?.let { "Add to ${it.pack.title}" } ?: "Add to a pack" }
                    .padding(start = size.hPad, end = if (showLabel) 10.dp else 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                val inDefault = default != null && sticker.sha256 in default.stickers
                KdsIcon(if (inDefault) R.drawable.ic_kds_check else R.drawable.ic_kds_folder, size.icon, fg)
                if (showLabel) {
                    Text(
                        when {
                            default == null -> "Add to pack"
                            inDefault -> "In ${default.pack.title}"
                            else -> "Add to ${default.pack.title}"
                        },
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = fg,
                        style = Kds.type.bodyStrong.merge(TextStyle(fontSize = size.fontSize.sp)),
                    )
                }
            }
            Box(Modifier.width(1.dp).height(size.height / 2).background(Kds.colors.border))
            Box(
                Modifier.height(size.height).clickable(enabled = enabled, role = Role.Button) { open = true }
                    .semantics { contentDescription = "Choose a pack" }.padding(start = 8.dp, end = 12.dp),
                contentAlignment = Alignment.Center,
            ) { KdsIcon(R.drawable.ic_kds_chev_d, size.icon, fg) }
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            shape = RoundedCornerShape(KdsRadius.xl), containerColor = Kds.colors.background,
            border = androidx.compose.foundation.BorderStroke(1.dp, Kds.colors.border), shadowElevation = 12.dp,
            modifier = Modifier.widthIn(min = 240.dp, max = 320.dp),
        ) {
            Text(if (sticker.isAnimated) "Add to an animated pack in WhatsApp" else "Add to a pack in WhatsApp",
                style = Kds.type.caption, color = Kds.colors.mutedForeground, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            mine.forEach { info ->
                val inIt = sticker.sha256 in info.stickers
                val full = info.count >= StickerPacks.MAX
                DropdownMenuItem(
                    enabled = !inIt && !full,
                    onClick = { open = false; actions.addToPack(sticker, info.pack, null) },
                    leadingIcon = { KdsIcon(R.drawable.ic_kds_folder, 18.dp, fg) },
                    text = {
                        Column {
                            Text(info.pack.title, style = Kds.type.bodyStrong, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${info.count} of ${StickerPacks.MAX} · " + if (info.added) "in WhatsApp" else "not in WhatsApp yet",
                                style = Kds.type.caption, color = Kds.colors.mutedForeground)
                        }
                    },
                    trailingIcon = when {
                        inIt -> ({ KdsBadge("Added", BadgeTone.SOFT) })
                        full -> ({ KdsBadge("Full", BadgeTone.SECONDARY) })
                        else -> null
                    },
                )
            }
            if (mine.isNotEmpty()) HorizontalDivider(color = Kds.colors.border, modifier = Modifier.padding(vertical = 4.dp))
            DropdownMenuItem(
                onClick = { open = false; naming = true },
                leadingIcon = { KdsIcon(R.drawable.ic_kds_folder, 18.dp, fg) },
                text = { Text("New pack…", style = Kds.type.bodyStrong, color = fg) },
            )
        }
    }
    if (naming) {
        NameDialog(
            title = "New pack",
            description = "A ${if (sticker.isAnimated) "pack of animated stickers" else "sticker pack"} for WhatsApp. " +
                "It goes into WhatsApp once it has ${StickerPacks.MIN} stickers (${StickerPacks.MAX} at most).",
            initial = defaultName, confirmLabel = "Create and add",
            onConfirm = { actions.addToPack(sticker, null, it); naming = false }, onDismiss = { naming = false },
        )
    }
}
