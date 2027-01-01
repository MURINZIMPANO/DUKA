package com.duka.app.ui.screens.v3

/**
 * Client Discover Screen (C1) — "Find a shop" + "Products" home.
 *
 * The client home screen now starts on Products with a Shops/Products toggle.
 * Search uses the shared UnifiedSearchBar (same UI + live suggestions as Explore).
 * Store name badge under each product card shows the holding shop.
 *
 * SCOPE-GUARD: READS from V1/V2 Business and ShopRating tables (read-only).
 * All distance/rating data is locally-mock.
 */

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Shop
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import coil.compose.AsyncImage
import com.duka.app.R
import com.duka.app.data.local.entity.Business
import com.duka.app.data.repository.BusinessRepository
import com.duka.app.data.repository.ShopRatingRepository
import com.duka.app.domain.MockDistanceCalculator
import com.duka.app.ui.components.DecorativeBackdrop
import com.duka.app.ui.components.DukaPage
import com.duka.app.ui.theme.Amber
import com.duka.app.ui.theme.Canvas
import com.duka.app.ui.theme.Clay
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import com.duka.phase3.data.RemoteShopProduct
import com.duka.phase3.ui.UnifiedSearchBar
import com.duka.phase3.ui.buildSearchSuggestions
import com.duka.phase3.ui.tasteFromPurchases
import com.duka.phase4.sync.ClientPurchaseSyncService
import kotlinx.coroutines.flow.flowOf

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ClientDiscoverScreen(
    businessRepository: BusinessRepository,
    shopRatingRepository: ShopRatingRepository,
    onBusinessSelected: (Long) -> Unit,
    onBack: (() -> Unit)? = null,
    onNavigateToProfile: (() -> Unit)? = null,
    onNavigateToSettings: (() -> Unit)? = null,
    onLogout: (() -> Unit)? = null,
    phase3Repository: com.duka.phase3.data.Phase3Repository? = null,
    onShopRemoteSelected: ((shopRemoteId: String, shopName: String) -> Unit)? = null,
    clientUserId: Long = 0L,
    purchaseService: ClientPurchaseSyncService? = null
) {
    var localBusinesses by remember { mutableStateOf<List<Business>>(emptyList()) }
    LaunchedEffect(Unit) {
        localBusinesses = runCatching { businessRepository.getAllOnce() }.getOrDefault(emptyList())
    }
    val remoteShops by phase3Repository?.observeAllShops()?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList<com.duka.app.data.local.entity.ExploreShop>()) }
    val allProducts by (phase3Repository?.observeAllProducts() ?: flowOf(emptyList()))
        .collectAsState(initial = emptyList())
    val purchases by (if (purchaseService != null && clientUserId > 0L) {
        purchaseService.observeClientPurchases(clientUserId)
    } else flowOf(emptyList())).collectAsState(initial = emptyList())
    val taste = remember(purchases) { tasteFromPurchases(purchases) }

    // Keep Explore shops + public catalogs fresh for the home screen.
    LaunchedEffect(phase3Repository) {
        if (phase3Repository != null) {
            while (true) {
                runCatching { phase3Repository.refresh("Kigali") }
                kotlinx.coroutines.delay(20_000)
            }
        }
    }

    val entries = remember(localBusinesses, remoteShops) {
        val remote = remoteShops.map { shop ->
            DiscoverEntry(
                key = "r:${shop.remoteId}",
                name = shop.name,
                category = shop.category,
                district = shop.district,
                motto = shop.motto,
                coverImageUrl = shop.coverImageUrl,
                rating = shop.ratingAverage,
                ratingCount = shop.ratingCount,
                businessId = null,
                shopRemoteId = shop.remoteId
            )
        }
        val local = localBusinesses.map { biz ->
            DiscoverEntry(
                key = "l:${biz.id}",
                name = biz.name,
                category = biz.type,
                district = biz.district,
                motto = biz.motto,
                coverImageUrl = "",
                rating = 0.0,
                ratingCount = 0,
                businessId = biz.id,
                shopRemoteId = null
            )
        }
        remote + local.filter { l -> remote.none { it.name.equals(l.name, ignoreCase = true) } }
    }

    val shopNames = remember(remoteShops) { remoteShops.associate { it.remoteId to it.name } }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf("Nearby") }
    var showProfileSheet by remember { mutableStateOf(false) }
    // Default to Products so users can browse products directly.
    var viewMode by rememberSaveable { mutableStateOf("products") }

    val filters = listOf(
        Triple("Nearby", Icons.Outlined.NearMe, true),
        Triple("Best price", Icons.Outlined.LocalOffer, true),
        Triple("Top rated", Icons.Outlined.Star, true)
    )

    val suggestions = remember(searchQuery, remoteShops, allProducts, taste) {
        buildSearchSuggestions(searchQuery, remoteShops, allProducts, taste)
    }

    val filteredBusinesses = entries.filter { entry ->
        searchQuery.isBlank() || listOf(entry.name, entry.category, entry.district, entry.motto)
            .any { it.contains(searchQuery.trim(), ignoreCase = true) }
    }.let { list ->
        when (selectedFilter) {
            "Nearby" -> list.sortedBy { MockDistanceCalculator.computeDistance(it.name) }
            "Top rated" -> list.sortedWith(compareByDescending<DiscoverEntry> { it.ratingCount > 0 }.thenByDescending { it.rating })
            else -> list
        }
    }

    val filteredProducts = remember(allProducts, searchQuery, taste, shopNames) {
        val q = searchQuery.trim().lowercase()
        allProducts.filter { p ->
            q.isBlank() || p.name.lowercase().contains(q) || p.category.lowercase().contains(q) ||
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
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Canvas)
    ) {
        DecorativeBackdrop(
            page = DukaPage.CLIENT_DISCOVER,
            modifier = Modifier.fillMaxSize()
        )

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                stringResource(R.string.discover_eyebrow),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = OnSurfaceVariant,
                                    fontSize = 11.sp
                                )
                            )
                            Text(
                                stringResource(R.string.discover_title),
                                color = White,
                                style = MaterialTheme.typography.headlineMedium
                            )
                        }
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Back",
                                    tint = White
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { showProfileSheet = true }) {
                            Icon(
                                Icons.Outlined.AccountCircle,
                                contentDescription = "Profile",
                                tint = White
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest)
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Shared search bar + live suggestions (same component as Explore).
                UnifiedSearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = stringResource(R.string.discover_search_hint),
                    suggestions = suggestions,
                    onSuggestionClick = { suggestion ->
                        searchQuery = suggestion.label
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )

                // Shops / Products toggle — Products is the default.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("products" to "Products", "shops" to "Shops").forEach { (key, label) ->
                        val selected = viewMode == key
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewMode = key },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) Forest else White,
                            border = BorderStroke(1.dp, if (selected) Forest else Mist)
                        ) {
                            Text(
                                label,
                                modifier = Modifier.padding(vertical = 10.dp),
                                textAlign = TextAlign.Center,
                                color = if (selected) White else Ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Filter chips — shops view only.
                if (viewMode == "shops") {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        filters.forEach { (filter, icon, _) ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = { Text(filter) },
                                leadingIcon = {
                                    Icon(
                                        icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Forest,
                                    selectedLabelColor = White,
                                    selectedLeadingIconColor = White,
                                    containerColor = White,
                                    labelColor = Ink
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    borderColor = Mist,
                                    selectedBorderColor = Forest
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 96.dp // leave room above bottom navigation bar
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (viewMode == "products") {
                        if (filteredProducts.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            Icons.Outlined.Shop,
                                            contentDescription = "No products found",
                                            modifier = Modifier.size(48.dp),
                                            tint = OnSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            if (searchQuery.isBlank()) "No products published yet — shops appear here once they sync to Duka."
                                            else "No products match your search.",
                                            style = MaterialTheme.typography.bodyMedium.copy(color = OnSurfaceVariant)
                                        )
                                    }
                                }
                            }
                        } else {
                            itemsIndexed(filteredProducts) { index, product ->
                                var visible by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit) {
                                    kotlinx.coroutines.delay((index * 40).toLong())
                                    visible = true
                                }
                                AnimatedVisibility(
                                    visible = visible,
                                    enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = FastOutSlowInEasing))
                                ) {
                                    ProductHomeCard(
                                        product = product,
                                        shopName = shopNames[product.shopId] ?: "Unknown shop",
                                        onClick = {
                                            if (product.shopId.isNotBlank() && onShopRemoteSelected != null) {
                                                onShopRemoteSelected(product.shopId, shopNames[product.shopId] ?: "Shop")
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        if (filteredBusinesses.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            Icons.Outlined.Storefront,
                                            contentDescription = "No shops found",
                                            modifier = Modifier.size(48.dp),
                                            tint = OnSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            stringResource(R.string.discover_empty),
                                            style = MaterialTheme.typography.bodyMedium.copy(color = OnSurfaceVariant)
                                        )
                                    }
                                }
                            }
                        }

                        itemsIndexed(filteredBusinesses) { index, entry ->
                            var visible by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) {
                                kotlinx.coroutines.delay((index * 40).toLong())
                                visible = true
                            }
                            AnimatedVisibility(
                                visible = visible,
                                enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = FastOutSlowInEasing))
                            ) {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (entry.shopRemoteId != null && onShopRemoteSelected != null) {
                                                onShopRemoteSelected(entry.shopRemoteId, entry.name)
                                            } else {
                                                entry.businessId?.let { onBusinessSelected(it) }
                                            }
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (entry.coverImageUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = entry.coverImageUrl,
                                                contentDescription = entry.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(56.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                            )
                                            Spacer(Modifier.width(12.dp))
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                entry.name,
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                                            )
                                            if (entry.motto.isNotBlank()) {
                                                Text(
                                                    entry.motto,
                                                    style = MaterialTheme.typography.bodySmall.copy(color = Forest),
                                                    maxLines = 1
                                                )
                                            }
                                            Text(
                                                listOfNotNull(
                                                    entry.category.takeIf { it.isNotBlank() },
                                                    entry.district.takeIf { it.isNotBlank() },
                                                    String.format("%.1f", MockDistanceCalculator.computeDistance(entry.name)) + " km"
                                                ).joinToString(" • "),
                                                style = MaterialTheme.typography.bodySmall.copy(color = OnSurfaceVariant)
                                            )
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (entry.ratingCount > 0) Amber.copy(alpha = 0.1f) else Mist
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                if (entry.ratingCount > 0) {
                                                    Icon(
                                                        Icons.Filled.Star,
                                                        contentDescription = "Rating",
                                                        modifier = Modifier.size(16.dp),
                                                        tint = Amber
                                                    )
                                                    Text(
                                                        "%.1f".format(entry.rating),
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            color = Amber,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    )
                                                } else {
                                                    Text(
                                                        "New",
                                                        style = MaterialTheme.typography.labelSmall.copy(color = OnSurfaceVariant)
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
            }
        }
    }

    // Profile bottom sheet with Settings and Logout
    if (showProfileSheet) {
        ModalBottomSheet(
            onDismissRequest = { showProfileSheet = false },
            sheetState = rememberModalBottomSheetState()
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    "Profile",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showProfileSheet = false
                            onNavigateToSettings?.invoke()
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.AccountCircle,
                        contentDescription = null,
                        tint = Forest,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text("Settings", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showProfileSheet = false
                            onLogout?.invoke()
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                        tint = Clay,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text("Log out", style = MaterialTheme.typography.bodyMedium.copy(color = Clay))
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ProductHomeCard(
    product: RemoteShopProduct,
    shopName: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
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
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    product.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    product.category.takeIf { it.isNotBlank() },
                    if (product.stockQuantity >= 0) {
                        if (product.stockQuantity > 0) "${product.stockQuantity} in stock" else "Out of stock"
                    } else null
                ).joinToString(" • ")
                if (meta.isNotBlank()) {
                    Text(meta, fontSize = 11.sp, color = OnSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                // Holding store name badge underneath the product.
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Forest.copy(alpha = 0.1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Storefront,
                            contentDescription = null,
                            tint = Forest,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            shopName,
                            fontSize = 10.sp,
                            color = Forest,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "₣%,.0f".format(product.price),
                fontWeight = FontWeight.Bold,
                color = Forest,
                fontSize = 14.sp
            )
        }
    }
}

private data class DiscoverEntry(
    val key: String,
    val name: String,
    val category: String,
    val district: String,
    val motto: String,
    val coverImageUrl: String,
    val rating: Double,
    val ratingCount: Int,
    val businessId: Long?,
    val shopRemoteId: String?
)
