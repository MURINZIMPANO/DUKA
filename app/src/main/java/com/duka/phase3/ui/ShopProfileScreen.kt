package com.duka.phase3.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.duka.app.ui.theme.Amber
import com.duka.app.ui.theme.Canvas
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White

/**
 * Phase 3 — Shop Profile, opened from an Explore card.
 * Cover banner, identity block, Message button (opens Owner↔Client chat),
 * and a clean product grid scoped to this shop. Data comes from the local
 * cache (offline-safe); a best-effort refresh pulls the live catalog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShopProfileScreen(
    repository: com.duka.phase3.data.Phase3Repository,
    shopRemoteId: String,
    onBack: () -> Unit,
    onMessageShop: (shopRemoteId: String, shopName: String) -> Unit,
    // Phase 4: optional purchase entry point; default null keeps every existing caller compiling.
    onBuyProduct: ((product: com.duka.phase3.data.RemoteShopProduct) -> Unit)? = null
) {
    val context = LocalContext.current
    val shop by repository.observeShop(shopRemoteId).collectAsState(initial = null)
    val products by repository.observeShopProducts(shopRemoteId).collectAsState(initial = emptyList())

    // Best-effort catalog refresh; cached rows still render if offline.
    LaunchedEffect(shopRemoteId) {
        repository.refreshShopProducts(shopRemoteId)
    }

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                title = { Text(shop?.name ?: "Shop", color = White, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(categoryAccent(shop?.category ?: "").copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!shop?.coverImageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = shop?.coverImageUrl.orEmpty(),
                            contentDescription = shop?.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            categoryIcon(shop?.category ?: ""),
                            contentDescription = null,
                            tint = categoryAccent(shop?.category ?: ""),
                            modifier = Modifier.size(52.dp)
                        )
                    }
                }
            }

            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        shop?.name ?: "Unknown shop",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Ink
                    )
                    if (!shop?.motto.isNullOrBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            shop!!.motto,
                            fontSize = 14.sp,
                            color = OnSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryBadge(shop?.category ?: "")
                        Spacer(Modifier.width(10.dp))
                        if ((shop?.ratingCount ?: 0) > 0) {
                            Icon(Icons.Filled.Star, contentDescription = null, tint = Amber, modifier = Modifier.size(15.dp))
                            Text(
                                " %.1f (%d)".format(shop?.ratingAverage ?: 0.0, shop?.ratingCount ?: 0),
                                fontSize = 13.sp, color = Ink
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(shop?.district ?: "", fontSize = 13.sp, color = OnSurfaceVariant)
                    }
                    if (!shop?.details.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            shop!!.details,
                            fontSize = 13.sp,
                            color = Ink.copy(alpha = 0.8f)
                        )
                    }
                    val phone = shop?.phone.orEmpty()
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onMessageShop(shopRemoteId, shop?.name ?: "Shop") },
                            colors = ButtonDefaults.buttonColors(containerColor = Forest, contentColor = White),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Message")
                        }
                        if (phone.isNotBlank()) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Forest, contentColor = White)
                            ) {
                                Icon(Icons.Outlined.Phone, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Call")
                            }
                        }
                    }
                    if (phone.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(phone, fontSize = 12.sp, color = Forest, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            item {
                Text(
                    "Products",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ink
                )
            }

            if (products.isEmpty()) {
                item {
                    Text(
                        "No products published yet.",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = OnSurfaceVariant,
                        fontSize = 14.sp
                    )
                }
            } else {
                items(products, key = { it.remoteId }) { product ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            // Phase 4: tap a product to open the purchase sheet (no-op when unset).
                            .then(
                                if (onBuyProduct != null) {
                                    Modifier.clickable { onBuyProduct(product) }
                                } else {
                                    Modifier
                                }
                            ),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (product.imageUrl.isNotBlank()) {
                                AsyncImage(
                                    model = product.imageUrl,
                                    contentDescription = product.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(categoryAccent(product.category).copy(alpha = 0.12f), RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        categoryIcon(product.category),
                                        contentDescription = null,
                                        tint = categoryAccent(product.category),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(product.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Ink)
                                val meta = listOfNotNull(
                                    product.category.takeIf { it.isNotBlank() },
                                    if (product.stockQuantity >= 0) {
                                        if (product.stockQuantity > 0) "${product.stockQuantity} in stock" else "Out of stock"
                                    } else null
                                ).joinToString(" • ")
                                if (meta.isNotBlank()) {
                                    Text(meta, fontSize = 11.sp, color = OnSurfaceVariant)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "₣%,.0f".format(product.price),
                                    fontWeight = FontWeight.Bold,
                                    color = Forest,
                                    fontSize = 14.sp
                                )
                                if (onBuyProduct != null && product.stockQuantity == 0) {
                                    Text("Sold out", fontSize = 10.sp, color = com.duka.app.ui.theme.Clay)
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
