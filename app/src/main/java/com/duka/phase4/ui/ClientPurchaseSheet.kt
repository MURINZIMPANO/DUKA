package com.duka.phase4.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.duka.app.ui.components.DukaPrimaryButton
import com.duka.app.ui.theme.Clay
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import com.duka.phase3.data.RemoteShopProduct
import com.duka.phase4.sync.ClientPurchaseSyncService
import kotlinx.coroutines.launch
/**
 * Phase 4 — Purchase bottom sheet, opened by tapping a product on a Shop Profile.
 * Quantity selector, server-verified Mobile Money payment (payment_intents +
 * duka_confirm_payment RPC), and a Buy button that records the purchase only
 * after server confirmation, then navigates to the receipt.
 *
 * OFFLINE HANDLING (binding spec): the record is always created (local-first);
 * whether the backend confirmed it is shown from syncState. When the push failed
 * the sheet says "Purchase pending — will complete when you're back online" and
 * the Buy button becomes "Done" — never a fake success, never a silent failure.
 *
 * DESIGN RULES: reuses DukaPrimaryButton + theme tokens only; no inline styling
 * beyond layout, no emoji icons (material icons only), matching Phase 3 sheets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientPurchaseSheet(
    product: RemoteShopProduct,
    shopRemoteId: String,
    shopName: String,
    clientUserId: Long,
    service: ClientPurchaseSyncService,
    onDismiss: () -> Unit,
    onPurchaseRecorded: (remoteId: String, pending: Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    val maxQty = if (product.stockQuantity >= 0) product.stockQuantity.coerceAtLeast(0).coerceAtMost(99) else 99
    var quantity by remember(product.remoteId) { mutableIntStateOf(1) }
    LaunchedEffect(maxQty) {
        if (maxQty > 0 && quantity > maxQty) quantity = maxQty
    }
    var recording by remember { mutableStateOf(false) }
    var pendingOffline by remember { mutableStateOf(false) }
    var recordedRemoteId by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val syncState by service.syncState.collectAsState()
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = { if (!recording) onDismiss() },
        sheetState = sheetState,
        containerColor = White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            if (product.imageUrl.isNotBlank()) {
                AsyncImage(
                    model = product.imageUrl,
                    contentDescription = product.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
                Spacer(Modifier.height(12.dp))
            }
            Text(
                product.name,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Ink
            )
            if (product.category.isNotBlank()) {
                Text(product.category, fontSize = 12.sp, color = OnSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "₣%,.0f".format(product.price) + " each",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Forest,
                    modifier = Modifier.weight(1f)
                )
                if (product.stockQuantity >= 0) {
                    Text(
                        if (product.stockQuantity > 0) "${product.stockQuantity} in stock" else "Out of stock",
                        fontSize = 12.sp,
                        color = if (product.stockQuantity > 0) OnSurfaceVariant else Clay
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            // Quantity selector — the one control this sheet exists for.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Quantity", fontSize = 14.sp, color = OnSurfaceVariant, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(10.dp), color = Mist) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (quantity > 1) quantity-- },
                            enabled = quantity > 1 && !recording
                        ) {
                            Icon(
                                Icons.Filled.Remove, contentDescription = "Decrease quantity",
                                tint = if (quantity > 1) Forest else OnSurfaceVariant
                            )
                        }
                        Text(
                            "$quantity",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = Ink,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                        IconButton(onClick = { if (quantity < maxQty) quantity++ }, enabled = quantity < maxQty && !recording) {
                            Icon(
                                Icons.Filled.Add, contentDescription = "Increase quantity",
                                tint = if (quantity < maxQty) Forest else OnSurfaceVariant
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            // Payment method — server-verified payment intent flow.
            Text("Payment method", fontSize = 12.sp, color = OnSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Mist,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "Mobile Money",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Forest
                    )
                    Text(
                        "Payment is verified by the server before the order is recorded.",
                        fontSize = 11.sp,
                        color = OnSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            // Total
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("Total", fontSize = 14.sp, color = OnSurfaceVariant, modifier = Modifier.weight(1f))
                Text(
                    "₣%,.0f".format(product.price * quantity),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Forest
                )
            }
            Spacer(Modifier.height(16.dp))

            // Failure / pending notice — visible, never silent, retryable.
            val notice = errorMessage ?: if (pendingOffline) {
                "Payment pending — not confirmed by the server yet. Tap Retry payment."
            } else null
            if (notice != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Clay.copy(alpha = 0.1f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.CloudOff, contentDescription = null,
                            tint = Clay, modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            notice,
                            fontSize = 12.sp, color = Clay
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (maxQty <= 0) {
                Text(
                    "This product is out of stock.",
                    fontSize = 12.sp, color = Clay,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            DukaPrimaryButton(
                text = when {
                    recording -> "Processing payment…"
                    pendingOffline -> "Retry payment"
                    else -> "Pay ₣%,.0f".format(product.price * quantity)
                },
                onClick = {
                    if (recording) return@DukaPrimaryButton
                    if (pendingOffline && recordedRemoteId.isNotBlank()) {
                        recording = true
                        errorMessage = null
                        scope.launch {
                            val updated = service.retryPurchase(recordedRemoteId)
                            recording = false
                            if (updated != null && !updated.pendingPush) {
                                pendingOffline = false
                                onPurchaseRecorded(recordedRemoteId, false)
                            } else {
                                errorMessage = service.syncState.value.lastError
                                    ?: "Payment still not confirmed. Check your connection and retry."
                            }
                        }
                    } else {
                        if (quantity <= 0 || quantity > maxQty || product.stockQuantity == 0) {
                            errorMessage = "Invalid quantity or out of stock."
                            return@DukaPrimaryButton
                        }
                        recording = true
                        errorMessage = null
                        pendingOffline = false
                        val qty = quantity
                        val price = product.price
                        scope.launch {
                            val purchase = service.recordPurchase(
                                shopRemoteId = shopRemoteId,
                                shopName = shopName,
                                productName = product.name,
                                unitPrice = price,
                                quantity = qty,
                                clientUserId = clientUserId,
                                category = product.category
                            )
                            recordedRemoteId = purchase.remoteId
                            recording = false
                            if (!purchase.pendingPush) {
                                onPurchaseRecorded(purchase.remoteId, false)
                            } else {
                                pendingOffline = true
                                errorMessage = service.syncState.value.lastError
                                    ?: "Payment not confirmed by the server. Tap Retry payment."
                            }
                        }
                    }
                },
                enabled = !recording && maxQty > 0
            )
        }
    }
}
