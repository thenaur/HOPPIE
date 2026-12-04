package com.example.hoppie.features.library.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hoppie.R
import com.example.hoppie.core.components.smallIconPainter
import com.example.hoppie.core.theme.HoppieBlue
import com.example.hoppie.core.theme.HoppieFileSize
import com.example.hoppie.core.theme.HoppieLinkBlue
import com.example.hoppie.core.theme.HoppiePurple
import com.example.hoppie.data.repository.LibrarySortOption
import com.example.hoppie.features.library.LibraryCategoryFilter
import com.example.hoppie.features.library.LibraryViewMode

private val ControlBorder = Color(0xFFDCE4F2)
private val CategoryCardShape = RoundedCornerShape(20.dp)
private val CategoryCardBorder = Color(0xFFE7EDF7)
private val CategoryActiveFill = Color(0xFFEEF5FF)

@Composable
internal fun LibraryTitleSection(modifier: Modifier = Modifier) {
    Text(
        text = "Library",
        color = HoppiePurple.copy(alpha = 0.85f),
        style = MaterialTheme.typography.headlineSmall.copy(
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.Bold
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
internal fun LibrarySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(CircleShape)
            .background(Color.White, CircleShape)
            .border(1.dp, ControlBorder, CircleShape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.ic_library_search),
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "Search received files",
                    color = HoppieFileSize.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = HoppiePurple),
                cursorBrush = SolidColor(HoppiePurple),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Text(
                text = "×",
                color = HoppieFileSize,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "Clear search") { onQueryChange("") }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
internal fun LibraryCategoryCardsGrid(
    selected: LibraryCategoryFilter,
    categoryCounts: Map<LibraryCategoryFilter, Int>,
    onSelect: (LibraryCategoryFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val categories = LibraryCategoryFilter.cardCategories
    val textMeasurer = rememberTextMeasurer(cacheSize = 32)
    val typography = MaterialTheme.typography
    val baseLabelStyle = remember(typography.labelLarge) {
        typography.labelLarge.copy(lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
    }
    val countStyle = remember(typography.bodySmall) {
        typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp)
    }
    val countLabels = remember(categoryCounts) {
        categories.map { categoryCountLabel(categoryCounts[it] ?: 0) }.distinct()
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val spacing = 8.dp
        val horizontalPadding = 4.dp
        val density = LocalDensity.current
        val cardWidth = with(density) {
            ((constraints.maxWidth - 2 * spacing.roundToPx()) / 3).coerceAtLeast(1).toDp()
        }
        val textWidth = with(density) {
            (cardWidth.roundToPx() - 2 * horizontalPadding.roundToPx()).coerceAtLeast(1)
        }
        val labelStyle = remember(textMeasurer, baseLabelStyle, textWidth) {
            (26 downTo 16).asSequence()
                .map { baseLabelStyle.copy(fontSize = (it / 2f).sp) }
                .firstOrNull { style ->
                    categories.all { category ->
                        textMeasurer.measure(category.label, style, softWrap = false).size.width <= textWidth
                    }
                } ?: baseLabelStyle.copy(fontSize = 8.sp)
        }
        val textConstraints = Constraints(maxWidth = textWidth)
        val labelHeight = remember(textMeasurer, labelStyle, textConstraints, density) {
            with(density) {
                categories.maxOf {
                    textMeasurer.measure(it.label, labelStyle, constraints = textConstraints).size.height
                }.toDp()
            }
        }
        val countHeight = remember(textMeasurer, countLabels, countStyle, textConstraints, density) {
            with(density) {
                countLabels.maxOf {
                    textMeasurer.measure(it, countStyle, constraints = textConstraints).size.height
                }.toDp()
            }
        }
        val cardHeight = maxOf(114.dp, 72.dp + labelHeight + countHeight)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing)
        ) {
            categories.chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally)
                ) {
                    row.forEach { category ->
                        LibraryCategoryCard(
                            category = category,
                            count = categoryCounts[category] ?: 0,
                            isSelected = selected == category,
                            width = cardWidth,
                            height = cardHeight,
                            horizontalPadding = horizontalPadding,
                            labelStyle = labelStyle,
                            labelHeight = labelHeight,
                            countStyle = countStyle,
                            countHeight = countHeight,
                            onClick = { onSelect(category) }
                        )
                    }
                }
            }
        }
    }
}

private fun categoryCountLabel(count: Int): String = if (count == 1) "1 file" else "$count files"

@Composable
private fun LibraryCategoryCard(
    category: LibraryCategoryFilter,
    count: Int,
    isSelected: Boolean,
    width: Dp,
    height: Dp,
    horizontalPadding: Dp,
    labelStyle: TextStyle,
    labelHeight: Dp,
    countStyle: TextStyle,
    countHeight: Dp,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(width)
            .height(height)
            .shadow(
                elevation = if (isSelected) 6.dp else 4.dp,
                shape = CategoryCardShape,
                ambientColor = Color(0x1C2E3A59),
                spotColor = Color(0x1C2E3A59)
            )
            .clip(CategoryCardShape)
            .background(if (isSelected) CategoryActiveFill else Color.White, CategoryCardShape)
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) HoppiePurple else CategoryCardBorder,
                shape = CategoryCardShape
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        category.iconRes?.let { iconRes ->
            Image(
                painter = smallIconPainter(iconRes),
                contentDescription = null,
                modifier = Modifier.size(38.dp),
                contentScale = ContentScale.Fit
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(labelHeight), contentAlignment = Alignment.Center) {
            Text(
                text = category.label,
                color = HoppiePurple,
                style = labelStyle,
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().height(countHeight), contentAlignment = Alignment.TopCenter) {
            Text(
                text = categoryCountLabel(count),
                color = HoppieFileSize,
                style = countStyle,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
internal fun LibraryFilesSectionHeader(
    selectedCategory: LibraryCategoryFilter,
    sortOption: LibrarySortOption,
    viewMode: LibraryViewMode,
    onClearCategory: () -> Unit,
    onSelectSort: (LibrarySortOption) -> Unit,
    onToggleViewMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val heading = if (selectedCategory == LibraryCategoryFilter.All) {
        "Recent files"
    } else {
        selectedCategory.label
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = heading,
                color = HoppiePurple,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (selectedCategory != LibraryCategoryFilter.All) {
                Text(
                    text = "Show all",
                    color = HoppieLinkBlue,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(HoppieBlue.copy(alpha = 0.25f), CircleShape)
                        .clickable(role = Role.Button, onClick = onClearCategory)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClickLabel = "Change sort order") {
                            sortMenuExpanded = true
                        }
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_library_sort_down),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = sortOption.label,
                        color = HoppieFileSize,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false },
                    containerColor = Color.White
                ) {
                    LibrarySortOption.entries.forEach { option ->
                        val prefix = if (option == sortOption) "✓ " else "   "
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "$prefix${option.label}",
                                    color = HoppiePurple,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            onClick = {
                                sortMenuExpanded = false
                                onSelectSort(option)
                            }
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (viewMode == LibraryViewMode.List) "Switch to grid view" else "Switch to list view",
                        onClick = onToggleViewMode
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(
                        if (viewMode == LibraryViewMode.List) R.drawable.ic_library_grid else R.drawable.ic_library_list
                    ),
                    contentDescription = if (viewMode == LibraryViewMode.List) "Grid view" else "List view",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
