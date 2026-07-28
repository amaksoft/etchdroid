package eu.depau.etchdroid.ui.composables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import eu.depau.etchdroid.R
import eu.depau.etchdroid.catalog.CatalogItem
import eu.depau.etchdroid.catalog.OsCatalog
import eu.depau.etchdroid.catalog.OsCategory
import eu.depau.etchdroid.catalog.OsImage
import eu.depau.etchdroid.catalog.PiDevice
import eu.depau.etchdroid.catalog.UnsupportedCatalogImage
import eu.depau.etchdroid.utils.ktexts.toHRSize

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaspberryPiCatalogSheet(
    catalog: OsCatalog?,
    loading: Boolean,
    error: String?,
    downloadingImage: OsImage?,
    downloadProgress: Float?,
    remoteCatalogItems: Map<String, List<CatalogItem>>,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onSelectImage: (OsImage) -> Unit,
    onLoadCategory: (OsCategory) -> Unit,
    onCancelDownload: () -> Unit,
) {
    var path by remember(catalog) { mutableStateOf<List<OsCategory>>(emptyList()) }
    var selectedDevice by remember(catalog) { mutableStateOf<PiDevice?>(null) }
    val currentCategory = path.lastOrNull()
    val unfilteredItems = currentCategory?.subitemsUrl?.toString()?.let(remoteCatalogItems::get)
        ?: currentCategory?.items
        ?: catalog?.items.orEmpty()
    val visibleItems = unfilteredItems.filter { it.isCompatibleWith(selectedDevice) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (path.isNotEmpty()) {
                    IconButton(onClick = { path = path.dropLast(1) }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
                    }
                }
                Text(
                    path.lastOrNull()?.name ?: stringResource(R.string.raspberry_pi_images),
                    style = MaterialTheme.typography.titleLarge,
                )
            }

            val filterDevices = catalog?.devices.orEmpty().filter { it.tags.isNotEmpty() }
            if (filterDevices.isNotEmpty() && path.isEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                ) {
                    item {
                        FilterChip(
                            selected = selectedDevice == null,
                            onClick = { selectedDevice = null },
                            label = { Text(stringResource(R.string.all_models)) },
                        )
                    }
                    items(filterDevices, key = PiDevice::name) { device ->
                        FilterChip(
                            selected = selectedDevice == device,
                            onClick = { selectedDevice = device },
                            label = { Text(device.name) },
                        )
                    }
                }
            }

            when {
                loading && visibleItems.isEmpty() -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                error != null -> Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
                downloadingImage != null -> Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.downloading_image, downloadingImage.name),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (downloadProgress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(
                        progress = { downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = onCancelDownload, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cancel_download))
                    }
                }
                else -> LazyColumn {
                    items(visibleItems) { item ->
                        CatalogRow(
                            item,
                            onClick = {
                                when (item) {
                                    is OsCategory -> {
                                        if (item.items.isNotEmpty() || item.subitemsUrl != null) {
                                            path = path + item
                                            if (item.items.isEmpty() && item.subitemsUrl != null) {
                                                onLoadCategory(item)
                                            }
                                        }
                                    }
                                    is OsImage -> onSelectImage(item)
                                    is UnsupportedCatalogImage -> Unit
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

private fun CatalogItem.isCompatibleWith(device: PiDevice?): Boolean {
    if (device == null) return true
    return when (this) {
        is OsImage -> devices.isEmpty() || devices.any(device.tags::contains)
        is OsCategory -> subitemsUrl != null || items.any { it.isCompatibleWith(device) }
        is UnsupportedCatalogImage -> true
    }
}

@Composable
private fun CatalogRow(item: CatalogItem, onClick: () -> Unit) {
    val enabled = when (item) {
        is OsCategory -> item.items.isNotEmpty() || item.subitemsUrl != null
        is OsImage -> true
        is UnsupportedCatalogImage -> false
    }
    ListItem(
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
        leadingContent = {
            AsyncImage(
                model = item.icon?.toString(),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                contentScale = ContentScale.Fit,
            )
        },
        headlineContent = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(item.description, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item is OsImage) Text(
                    "${item.downloadSize.toHRSize()} - ${item.releaseDate}",
                    style = MaterialTheme.typography.labelMedium,
                )
                if (item is UnsupportedCatalogImage) Text(
                    item.reason,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        trailingContent = {
            Icon(
                if (item is OsCategory) Icons.Outlined.ChevronRight else Icons.Outlined.Download,
                contentDescription = null,
            )
        },
    )
}
