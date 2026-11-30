package io.github.mazilin.nautile.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.domain.model.AppPage
import io.github.mazilin.nautile.ui.designsystem.NautileSettingsScaffold
import io.github.mazilin.nautile.ui.theme.NautileSpacing

/**
 * 默认页全屏子页（R7-G3；DS-06 统一外壳，FR-N-20）。
 *
 * 选择立即写入 DataStore；返回根设置由 NavigationCoordinator 处理。
 */
@Composable
fun DefaultPageScreen(
    currentPage: AppPage,
    onSelect: (AppPage) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NautileSettingsScaffold(
        title = "默认页",
        onBack = onBack,
        backTestTag = "default_page_back",
        modifier = modifier,
    ) {
        Column(modifier = Modifier.selectableGroup()) {
            AppPage.entries.forEachIndexed { index, page ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = DEFAULT_PAGE_ROW_MIN_HEIGHT)
                        .selectable(
                            selected = page == currentPage,
                            onClick = { onSelect(page) },
                            role = Role.RadioButton,
                        )
                        .padding(
                            horizontal = NautileSpacing.space4,
                            vertical = NautileSpacing.space3,
                        )
                        .testTag("default_page_${page.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = page == currentPage, onClick = null)
                    Text(
                        text = appPageLabel(page),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = NautileSpacing.space3),
                    )
                }
                if (index < AppPage.entries.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = NautileSpacing.space4),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }
}

private val DEFAULT_PAGE_ROW_MIN_HEIGHT = 56.dp
