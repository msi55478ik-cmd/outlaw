package com.jarves.mh.ui.myagents

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.OrderTrack
import com.jarves.mh.outlaw.agents.Product
import com.jarves.mh.outlaw.agents.ProductList
import com.jarves.mh.outlaw.agents.Shop
import com.jarves.mh.outlaw.agents.SubscriptionList
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val PRODUCTS_TAG = "v020-products"
const val PRODUCT_BUY_TAG = "v020-product-buy-"
const val ORDER_CARD_TAG = "v020-order"
const val SUBS_CARD_TAG = "v020-subscriptions"
const val SUB_CANCEL_TAG = "v020-sub-cancel-"
const val SUB_CANCEL_YES_TAG = "v020-sub-cancel-yes"

/**
 * 0.2.0 W1: products side by side — a photo (or a quiet bag tile), at most two badges, the title, the rating, the price
 * and the shop; « Acheter » opens the purchase card below with the exact amount (test mode: nothing is paid before its
 * own « Payer »).
 */
@Composable
fun ProductCarousel(list: ProductList, modifier: Modifier = Modifier) {
    var buying by rememberSaveable(list.key) { mutableIntStateOf(-1) }
    Column(modifier.fillMaxWidth().testTag(PRODUCTS_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(list.items) { i, p -> ProductTile(p, i) { buying = i } }
        }
        list.items.getOrNull(buying)?.let { p -> PayActionCard(Shop.payAction(p), cardScope = list.key + "#" + buying) }
    }
}

@Composable
private fun ProductTile(p: Product, index: Int, onBuy: () -> Unit) {
    val c = OutlawTheme.colors
    val price = TestPayments.format(p.priceCents, p.currency)
    Column(
        Modifier.width(196.dp).clip(ContinuousCornerShape(18.dp)).background(if (c.isDark) androidx.compose.ui.graphics.Color(0xFF1C1C21) else androidx.compose.ui.graphics.Color.White)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(118.dp).clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.05f)), contentAlignment = Alignment.Center) {
            val bmp by produceState<android.graphics.Bitmap?>(null, p.image) {
                value = p.image?.takeIf { it.startsWith("/") }?.let { path -> withContext(Dispatchers.IO) { runCatching { decodeSampled(path, 400) }.getOrNull() } }
            }
            bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(118.dp)) }
                ?: Icon(OutlawIcons.ShoppingBag, null, tint = c.textTertiary, modifier = Modifier.size(32.dp))
            // Two badges at most, one under the other: a long one never cuts the other (« -20 % » stays whole).
            if (p.badges.isNotEmpty()) Column(Modifier.align(Alignment.TopStart).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                p.badges.take(Shop.MAX_BADGES).forEach { b ->
                    // Gauntlet R1 (design S9): « -20 % » stays « -20 % » in Arabic (left-to-right isolate).
                    Text("\u2066$b\u2069", style = IosType.caption2.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1,
                        modifier = Modifier.clip(CircleShape).background(c.background.copy(alpha = 0.92f)).padding(horizontal = 7.dp, vertical = 3.dp))
                }
            }
        }
        Text(p.title, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 40.dp))
        p.rating?.let { r ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Icon(OutlawIcons.Star, null, tint = IosTileColors.orange(c.isDark), modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(String.format(java.util.Locale.getDefault(), "%.1f", r), style = IosType.footnote, color = c.textSecondary)
            }
        }
        Text(price, style = IosType.headline, color = c.textPrimary)
        if (p.store.isNotBlank()) Text(p.store, style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        CardCapsule(stringResource(R.string.v020_shop_buy), filled = true, modifier = Modifier.fillMaxWidth().testTag(PRODUCT_BUY_TAG + index), onClick = onBuy)
    }
}

/** 0.2.0 W2: an order — carrier, when, and three steps (préparée · expédiée · livrée); a routine's newer block moves it on. */
@Composable
fun OrderTrackCard(o: OrderTrack, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val steps = listOf(R.string.v020_order_prepared, R.string.v020_order_shipped, R.string.v020_order_delivered)
    val at = o.stage.ordinal
    val stageName = stringResource(steps[at])
    CardShell(modifier.semantics { contentDescription = o.title + ", " + stageName }, ORDER_CARD_TAG) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(ContinuousCornerShape(9.dp)).background(IosTileColors.blue(c.isDark)), contentAlignment = Alignment.Center) {
                Icon(OutlawIcons.Truck, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(o.title, style = IosType.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = listOf(o.carrier, o.eta).filter { it.isNotBlank() }.joinToString(com.jarves.mh.ui.design.joinSeparator())
                if (sub.isNotBlank()) Text(sub, style = IosType.footnote, color = c.textSecondary)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            steps.forEachIndexed { i, s ->
                val done = i <= at
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(if (done) c.accent else c.textPrimary.copy(alpha = 0.12f)))
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(s), style = IosType.caption1.copy(fontWeight = if (i == at) FontWeight.W600 else FontWeight.W400), color = if (done) c.textPrimary else c.textSecondary, maxLines = 1)
                }
            }
        }
    }
}

/** 0.2.0 W3: the subscriptions — price and renewal; « Annuler » asks first, and only « Oui » tells the agent to cancel. */
@Composable
fun SubscriptionsCard(list: SubscriptionList, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val handler = LocalAgentCardHandler.current
    var asking by rememberSaveable(list.key) { mutableIntStateOf(-1) }
    var cancelled by rememberSaveable(list.key) { mutableStateOf(listOf<Int>()) }
    CardShell(modifier, SUBS_CARD_TAG) {
        Text(stringResource(R.string.v020_subs_title, list.items.size), style = IosType.headline, color = c.textPrimary)
        list.items.forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, style = IosType.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val price = if (s.priceCents > 0) TestPayments.format(s.priceCents, s.currency) else ""
                    val line = listOf(price, if (s.renews.isNotBlank()) stringResource(R.string.v020_subs_renews, s.renews) else "").filter { it.isNotBlank() }.joinToString(com.jarves.mh.ui.design.joinSeparator())
                    if (line.isNotBlank()) Text(line, style = IosType.footnote, color = c.textSecondary)
                }
                if (i in cancelled) Text(stringResource(R.string.v020_subs_asked), style = IosType.footnote, color = c.textSecondary)
                else Text(
                    stringResource(R.string.v020_subs_cancel), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.danger,
                    modifier = Modifier.heightIn(min = 48.dp).clip(CircleShape).clickableButton { asking = i }.padding(horizontal = 10.dp, vertical = 15.dp).testTag(SUB_CANCEL_TAG + i),
                )
            }
            if (asking == i) {
                Column(
                    Modifier.fillMaxWidth().clip(ContinuousCornerShape(12.dp)).background(c.textPrimary.copy(alpha = 0.04f)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.v020_subs_cancel_q, s.name), style = IosType.callout.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                    val yes = stringResource(R.string.v020_subs_cancel_words, s.name)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CardCapsule(stringResource(R.string.v020_rule_no), filled = false, modifier = Modifier.weight(1f)) { asking = -1 }
                        CardCapsule(stringResource(R.string.v020_rule_yes), filled = true, modifier = Modifier.weight(1f).testTag(SUB_CANCEL_YES_TAG)) {
                            if (handler?.onAnswer?.invoke(yes) != false) { cancelled = cancelled + i }
                            asking = -1
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.clickableButton(onClick: () -> Unit): Modifier = this.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)

/** Gauntlet R1 (code S10): a product photo decoded near its shown size (never a full camera bitmap in memory). */
internal fun decodeSampled(path: String, maxPx: Int): android.graphics.Bitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
    return android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
}
