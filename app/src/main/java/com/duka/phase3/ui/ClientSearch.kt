package com.duka.phase3.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.duka.app.data.local.entity.ExploreShop
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import com.duka.phase3.data.RemoteShopProduct
import com.duka.phase4.data.ClientPurchase

/** One live search suggestion shown by [UnifiedSearchBar]. */
data class SearchSuggestion(
    val label: String,
    val kind: String, // "product" | "shop" | "category"
    val subtitle: String = "",
    val shopRemoteId: String = "",
    val shopName: String = ""
)

/** Client taste derived from confirmed purchases (used for ranking). */
data class ClientTaste(
    val topProducts: List<String> = emptyList(),
    val topCategories: List<String> = emptyList()
) {
    val hasTaste: Boolean get() = topProducts.isNotEmpty() || topCategories.isNotEmpty()
}

fun tasteFromPurchases(purchases: List<ClientPurchase>): ClientTaste {
    if (purchases.isEmpty()) return ClientTaste()
    val productCounts = purchases.groupingBy { it.productName.lowercase() }.eachCount()
    val categoryCounts = purchases
        .filter { it.category.isNotBlank() }
        .groupingBy { it.category.lowercase() }
        .eachCount()
    return ClientTaste(
        topProducts = productCounts.entries.sortedByDescending { it.value }.map { it.key }.take(10),
        topCategories = categoryCounts.entries.sortedByDescending { it.value }.map { it.key }.take(10)
    )
}

/**
 * Shared live-suggestions builder for Discover and Explore.
 * Order: preferred products/categories first, then popular items, then categories.
 */
fun buildSearchSuggestions(
    query: String,
    shops: List<ExploreShop>,
    products: List<RemoteShopProduct>,
    taste: ClientTaste = ClientTaste(),
    limit: Int = 8
): List<SearchSuggestion> {
    val q = query.trim().lowercase()
    if (q.isBlank()) return emptyList()
    val shopNames = shops.associate { it.remoteId to it.name }

    val productHits = products.filter { p ->
        p.name.lowercase().contains(q) ||
            p.category.lowercase().contains(q) ||
            shopNames[p.shopId].orEmpty().lowercase().contains(q)
    }.sortedWith(
        compareBy<RemoteShopProduct> { p ->
            val productIdx = taste.topProducts.indexOfFirst { p.name.lowercase().contains(it) }
            val categoryIdx = taste.topCategories.indexOf(p.category.lowercase())
            when {
                productIdx >= 0 -> productIdx
                categoryIdx >= 0 -> 100 + categoryIdx
                else -> 1000
            }
        }.thenByDescending { it.stockQuantity }.thenBy { it.name }
    ).take(limit).map { p ->
        val shopName = shopNames[p.shopId].orEmpty()
        SearchSuggestion(
            label = p.name,
            kind = "product",
            subtitle = listOfNotNull(
                shopName.takeIf { it.isNotBlank() },
                p.category.takeIf { it.isNotBlank() }
            ).joinToString(" • "),
            shopRemoteId = p.shopId,
            shopName = shopName
        )
    }

    val shopHits = shops.filter { s ->
        s.name.lowercase().contains(q) ||
            s.category.lowercase().contains(q) ||
            s.district.lowercase().contains(q) ||
            s.motto.lowercase().contains(q)
    }.sortedWith(
        compareBy<ExploreShop> { s ->
            val categoryIdx = taste.topCategories.indexOf(s.category.lowercase())
            if (categoryIdx >= 0) categoryIdx else 1000
        }.thenByDescending { it.salesVelocity }
    ).take(limit).map { s ->
        SearchSuggestion(
            label = s.name,
            kind = "shop",
            subtitle = listOfNotNull(
                s.category.takeIf { it.isNotBlank() },
                s.district.takeIf { it.isNotBlank() }
            ).joinToString(" • "),
            shopRemoteId = s.remoteId,
            shopName = s.name
        )
    }

    val categoryHits = ExploreCategories.all
        .filter { it.name.lowercase().contains(q) && q.length >= 2 }
        .map { SearchSuggestion(label = it.name, kind = "category", subtitle = "Category") }

    return (productHits + shopHits + categoryHits)
        .distinctBy { it.kind + ":" + it.label }
        .take(limit)
}

/**
 * One search bar component shared by Client Discover and Explore.
 * Same UI, same live suggestions.
 */
@Composable
fun UnifiedSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    suggestions: List<SearchSuggestion>,
    onSuggestionClick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(placeholder, color = OnSurfaceVariant) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = Forest) },
            trailingIcon = {
                if (query.isNotBlank()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Clear search", tint = OnSurfaceVariant)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Forest,
                unfocusedBorderColor = Mist,
                focusedContainerColor = White,
                unfocusedContainerColor = White
            )
        )
        if (query.isNotBlank() && suggestions.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = White,
                border = BorderStroke(1.dp, Mist),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    suggestions.forEach { suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSuggestionClick(suggestion) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = when (suggestion.kind) {
                                    "product" -> Icons.Outlined.ShoppingBasket
                                    "shop" -> Icons.Outlined.Storefront
                                    else -> Icons.Outlined.Search
                                },
                                contentDescription = null,
                                tint = Forest,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    suggestion.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (suggestion.subtitle.isNotBlank()) {
                                    Text(
                                        suggestion.subtitle,
                                        fontSize = 11.sp,
                                        color = OnSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
