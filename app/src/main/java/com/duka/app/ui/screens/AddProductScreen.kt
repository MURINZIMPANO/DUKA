package com.duka.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material.icons.outlined.Fastfood
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.LocalDrink
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.duka.app.data.local.entity.Product
import com.duka.app.data.repository.BusinessRepository
import com.duka.app.data.repository.ProductRepository
import com.duka.app.ui.components.DecorativeBackdrop
import com.duka.app.ui.components.DecorativeDensity
import com.duka.app.ui.components.DukaPrimaryButton
import com.duka.app.ui.theme.Canvas
import com.duka.app.ui.theme.Forest
import com.duka.app.ui.theme.Ink
import com.duka.app.ui.theme.Mist
import com.duka.app.ui.theme.OnSurfaceVariant
import com.duka.app.ui.theme.White
import androidx.compose.ui.res.stringResource
import com.duka.app.R
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

private data class CategoryOption(val label: String, val icon: ImageVector)

private data class AutoFillTemplate(
    val name: String,
    val category: String,
    val price: String,
    val imageRes: String
)

private val CATEGORIES = listOf(
    CategoryOption("Food", Icons.Outlined.Fastfood),
    CategoryOption("Beverages", Icons.Outlined.LocalDrink),
    CategoryOption("Household", Icons.Outlined.LocalGroceryStore),
    CategoryOption("Personal Care", Icons.Outlined.Checkroom),
    CategoryOption("Electronics", Icons.Outlined.ElectricalServices),
    CategoryOption("Other", Icons.Outlined.Storefront)
)

@Composable
fun AddProductScreen(
    businessRepository: BusinessRepository,
    productRepository: ProductRepository,
    onBack: () -> Unit,
    mediaStorage: com.duka.app.data.media.MediaStorage? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val business by businessRepository.getSessionBusiness().collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var stockQuantity by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("") }
    var categoryExpanded by remember { mutableStateOf(false) }
    var showSuccess by remember { mutableStateOf(false) }
    var imageUri by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var cameraFilePath by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var photoError by remember { mutableStateOf<String?>(null) }

    val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture()
    ) { success ->
        val path = cameraFilePath
        if (success && path.isNotBlank() && java.io.File(path).exists()) {
            imageUri = path
            photoError = null
        } else {
            if (path.isNotBlank()) java.io.File(path).delete()
        }
    }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && mediaStorage != null) {
            val outFile = mediaStorage.createCameraOutputFile("camera")
            cameraFilePath = outFile.absolutePath
            cameraLauncher.launch(
                androidx.core.content.FileProvider.getUriForFile(
                    context, context.packageName + ".fileprovider", outFile
                )
            )
        } else if (!granted) {
            photoError = "Camera permission is required to take photos"
        }
    }
    val galleryLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && mediaStorage != null) {
            scope.launch {
                val stored = mediaStorage.persistFromUri(uri, "product_images")
                if (stored != null) {
                    imageUri = stored.localPath
                    photoError = null
                } else {
                    photoError = "Could not load the selected image"
                }
            }
        }
    }
    fun launchProductCamera() {
        if (mediaStorage == null) {
            photoError = "Photo storage is unavailable"
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.CAMERA
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            val outFile = mediaStorage.createCameraOutputFile("camera")
            cameraFilePath = outFile.absolutePath
            cameraLauncher.launch(
                androidx.core.content.FileProvider.getUriForFile(
                    context, context.packageName + ".fileprovider", outFile
                )
            )
        } else {
            permissionLauncher.launch(android.Manifest.permission.CAMERA)
        }
    }

    val recentProducts by productRepository.getRecentProducts(business?.id ?: 0L)
        .collectAsState(initial = emptyList())

    val isValid = name.isNotBlank() && price.isNotBlank() && stockQuantity.isNotBlank() && selectedCategory.isNotBlank()
    val currencyFormat = remember { NumberFormat.getNumberInstance(Locale.US) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.add_product_title), color = White) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest)
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().background(Canvas)) {
        // V3/V4: Decorative backdrop for Add Product screen
        DecorativeBackdrop(
            density = DecorativeDensity.Low,
            seed = 5,
            modifier = Modifier.fillMaxSize()
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(8.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = White),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Mist)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Product Photo",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = Ink)
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        if (imageUri.isNotBlank()) {
                            coil.compose.AsyncImage(
                                model = when {
                                    imageUri.startsWith("http") || imageUri.startsWith("android.resource://") -> imageUri
                                    else -> java.io.File(imageUri)
                                },
                                contentDescription = "Product photo",
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                androidx.compose.material3.TextButton(onClick = { launchProductCamera() }) {
                                    Text("Retake", color = Forest)
                                }
                                androidx.compose.material3.TextButton(
                                    onClick = {
                                        galleryLauncher.launch(
                                            androidx.activity.result.PickVisualMediaRequest(
                                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                            )
                                        )
                                    }
                                ) { Text("Change photo", color = Forest) }
                                androidx.compose.material3.TextButton(onClick = { imageUri = "" }) {
                                    Text("Remove", color = com.duka.app.ui.theme.Clay)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(64.dp)
                                        .clickable { launchProductCamera() },
                                    shape = RoundedCornerShape(12.dp),
                                    color = Canvas,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Mist)
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(androidx.compose.material.icons.Icons.Outlined.Storefront, contentDescription = null, tint = Forest)
                                        Text("Take Photo", style = MaterialTheme.typography.labelSmall.copy(color = Ink))
                                    }
                                }

                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(64.dp)
                                        .clickable {
                                            galleryLauncher.launch(
                                                androidx.activity.result.PickVisualMediaRequest(
                                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                                )
                                            )
                                        },
                                    shape = RoundedCornerShape(12.dp),
                                    color = Canvas,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Mist)
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(androidx.compose.material.icons.Icons.Outlined.Checkroom, contentDescription = null, tint = Forest)
                                        Text("Choose Gallery", style = MaterialTheme.typography.labelSmall.copy(color = Ink))
                                    }
                                }
                            }
                        }
                        if (photoError != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(photoError!!, color = com.duka.app.ui.theme.Clay, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Quick Auto-Fill Starter Templates
                Text("Quick Auto-Fill Templates:", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, color = Ink))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        AutoFillTemplate("Fresh Milk 1L", "Food", "1000", "ic_product_milk"),
                        AutoFillTemplate("Bread", "Food", "800", "ic_product_bread"),
                        AutoFillTemplate("Rice 5kg", "Household", "6500", "ic_product_rice")
                    ).forEach { tpl ->
                        val autoName = tpl.name
                        Surface(
                            modifier = Modifier.clickable {
                                name = autoName
                                selectedCategory = tpl.category
                                price = tpl.price
                                stockQuantity = "25"
                                // Auto-fill the image when a bundled template image exists;
                                // the owner can still retake, pick another photo, or remove it.
                                val resId = context.resources.getIdentifier(tpl.imageRes, "drawable", context.packageName)
                                if (resId != 0) {
                                    imageUri = "android.resource://${context.packageName}/drawable/${tpl.imageRes}"
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = Forest.copy(alpha = 0.1f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Forest.copy(alpha = 0.3f))
                        ) {
                            Text(
                                "+ $autoName",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium.copy(color = Forest, fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_product_name)) },
                    placeholder = { Text(stringResource(R.string.field_product_name_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Forest,
                        unfocusedBorderColor = Mist,
                        focusedContainerColor = White,
                        unfocusedContainerColor = White
                    )
                )

                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text(stringResource(R.string.field_price)) },
                    placeholder = { Text(stringResource(R.string.field_price_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Forest,
                        unfocusedBorderColor = Mist,
                        focusedContainerColor = White,
                        unfocusedContainerColor = White
                    )
                )

                OutlinedTextField(
                    value = stockQuantity,
                    onValueChange = { stockQuantity = it.filter { c -> c.isDigit() } },
                    label = { Text(stringResource(R.string.field_stock_quantity)) },
                    placeholder = { Text(stringResource(R.string.field_stock_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Forest,
                        unfocusedBorderColor = Mist,
                        focusedContainerColor = White,
                        unfocusedContainerColor = White
                    )
                )

                // Icon-labeled category picker (per spec)
                ExposedDropdownMenuBox(
                    expanded = categoryExpanded,
                    onExpandedChange = { categoryExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedCategory,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.field_category)) },
                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, "Dropdown") },
                        leadingIcon = {
                            val selectedOption = CATEGORIES.find { it.label == selectedCategory }
                            Icon(
                                selectedOption?.icon ?: Icons.Outlined.Storefront,
                                contentDescription = null,
                                tint = Forest
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Forest,
                            unfocusedBorderColor = Mist,
                            focusedContainerColor = White,
                            unfocusedContainerColor = White
                        )
                    )
                    ExposedDropdownMenu(
                        expanded = categoryExpanded,
                        onDismissRequest = { categoryExpanded = false }
                    ) {
                        CATEGORIES.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                leadingIcon = {
                                    Icon(option.icon, contentDescription = null, tint = Forest)
                                },
                                onClick = {
                                    selectedCategory = option.label
                                    categoryExpanded = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                DukaPrimaryButton(
                    text = stringResource(R.string.add_product_save),
                    onClick = {
                        val priceValue = price.toDoubleOrNull() ?: return@DukaPrimaryButton
                        val stockValue = stockQuantity.toIntOrNull() ?: return@DukaPrimaryButton
                        val businessId = business?.id ?: return@DukaPrimaryButton

                        scope.launch {
                            productRepository.addProduct(
                                Product(
                                    businessId = businessId,
                                    name = name.trim(),
                                    price = priceValue,
                                    stockQuantity = stockValue,
                                    category = selectedCategory,
                                    imageUri = imageUri
                                )
                            )
                            name = ""
                            price = ""
                            stockQuantity = ""
                            selectedCategory = ""
                            imageUri = ""
                            showSuccess = true
                        }
                    },
                    enabled = isValid
                )

                if (showSuccess) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Forest.copy(alpha = 0.1f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(R.string.add_product_saved),
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(color = Forest)
                        )
                    }
                }

                Text(
                    stringResource(R.string.add_product_recent),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = Ink
                    ),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            // Staggered animation for recently added products
            itemsIndexed(recentProducts) { index, product ->
                var visible by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay((index * 40).toLong())
                    visible = true
                }
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(300)) + slideInVertically(
                        tween(300, easing = FastOutSlowInEasing)
                    )
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = White)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                if (product.imageUri.isNotBlank()) {
                                    coil.compose.AsyncImage(
                                        model = when {
                                            product.imageUri.startsWith("http") || product.imageUri.startsWith("android.resource://") -> product.imageUri
                                            else -> java.io.File(product.imageUri)
                                        },
                                        contentDescription = product.name,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                Column {
                                    Text(product.name, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                                    Text(product.category, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text(
                                "RWF ${currencyFormat.format(product.price)}",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = Forest
                                )
                            )
                        }
                    }
                }
            }
        } // close LazyColumn
        } // close Box
    }
}
