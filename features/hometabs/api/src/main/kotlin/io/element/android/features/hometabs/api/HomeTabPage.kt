/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.hometabs.api

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.TopAppBarScrollBehaviorLayout
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.text.AdaptativeTitle
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.designsystem.utils.scaffoldScrollableContentInsets
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The root of a tab: a large title that stays, what leaves when the content scrolls down and returns when it scrolls back, and
 * the content, as Element's. The snackbar is the shell's.
 *
 * @param title the name of the tab.
 * @param scope what the shell gave to the tab.
 * @param modifier the modifier of the page.
 * @param titleModifier the title's modifier, such as the live region of Chats' «Connecting…».
 * @param actions the actions in the bar.
 * @param navigationIcon what stands before the title, such as the person's own avatar on Feed.
 * @param titleReplacement what takes the title's place while it is there, such as Feed's «new posts»; the bar keeps its height.
 * @param hasReadableWidth whether the content is a column of [spiralReadableWidth], so that the title and the actions stand over it.
 * @param belowTitle what leaves and returns under the title, such as the filters in use.
 * @param content the content. Its parameter is what a list adds to its content, [HomeTabScope.bottomBarPadding].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTabPage(
    title: String,
    scope: HomeTabScope,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    navigationIcon: @Composable () -> Unit = {},
    titleReplacement: (@Composable () -> Unit)? = null,
    hasReadableWidth: Boolean = false,
    belowTitle: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    // A list that scrolls to the top by itself does not bring back what is below the title
    HomeTabReselectionEffect(scope) { scrollBehavior.state.heightOffset = 0f }
    Scaffold(
        modifier = modifier,
        contentWindowInsets = scaffoldScrollableContentInsets,
        topBar = {
            Column(modifier = Modifier.background(ElementTheme.colors.bgCanvasDefault)) {
                TopAppBar(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .then(if (hasReadableWidth) Modifier.spiralReadableWidth() else Modifier),
                    title = {
                        titleReplacement?.invoke() ?: AdaptativeTitle(
                            title = title,
                            style = ElementTheme.typography.fontHeadingLgBold,
                            twoLinesStyle = ElementTheme.typography.fontHeadingSmMedium,
                            modifier = titleModifier,
                        )
                    },
                    actions = actions,
                    navigationIcon = navigationIcon,
                    windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = ElementTheme.colors.bgCanvasDefault,
                        scrolledContainerColor = ElementTheme.colors.bgCanvasDefault,
                    ),
                )
                belowTitle?.let {
                    TopAppBarScrollBehaviorLayout(scrollBehavior = scrollBehavior) { it() }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .then(
                    // On the content and not on the Scaffold, else the bar would consume the scrolls of its own content. Without
                    // something below the title there is no limit to what the connection consumes.
                    if (belowTitle == null) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
                )
        ) {
            content(scope.bottomBarPadding)
        }
    }
}

@PreviewsDayNight
@Composable
internal fun HomeTabPagePreview() = ElementPreview {
    val padding = lazyColumnContentPadding
    HomeTabPage(
        title = "Title",
        scope = object : HomeTabScope {
            override val bottomBarPadding: PaddingValues = padding
            override val reselections: Flow<Unit> = emptyFlow()
            override fun open(route: HomeRoute) = Unit
        },
        actions = {
            IconButton(onClick = {}) {
                Icon(imageVector = CompoundIcons.Search(), contentDescription = stringResource(CommonStrings.action_search))
            }
        },
        belowTitle = {
            Text(text = "Below the title", modifier = Modifier.padding(horizontal = 16.dp))
        },
    ) { contentPadding ->
        LazyColumn(contentPadding = contentPadding) {
            items(List(30) { "Row $it" }) {
                Text(text = it, modifier = Modifier.padding(16.dp))
            }
        }
    }
}
