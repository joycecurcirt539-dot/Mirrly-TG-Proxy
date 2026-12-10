/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.mirrly.tgproxy.ui.masque

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.masque.AppDnsRule
import com.mirrly.tgproxy.service.masque.DomainDnsRule
import com.mirrly.tgproxy.service.masque.GameAppDnsCatalog
import com.mirrly.tgproxy.service.masque.MasquePreferences
import com.mirrly.tgproxy.ui.InstalledAppEntry
import com.mirrly.tgproxy.ui.MirrlyActionDock
import com.mirrly.tgproxy.ui.MirrlyBottomSheetHeader
import com.mirrly.tgproxy.ui.MirrlyModalBottomSheet
import com.mirrly.tgproxy.ui.SettingsHelpButton
import com.mirrly.tgproxy.ui.SettingsInlineReveal
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.loadInstalledAppEntries
import com.mirrly.tgproxy.ui.renderBoundedAppIcon
import com.mirrly.tgproxy.ui.theme.AmoledBackground
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.AmoledSurfaceHigh
import com.mirrly.tgproxy.ui.theme.ProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.fadingEdges
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DnsRoutingRulesSheet(
    vpnColors: ProtocolColors,
    initialAppRules: List<AppDnsRule>,
    initialDomainRules: List<DomainDnsRule>,
    legacyCustomDomains: Set<String>,
    onSave: (List<AppDnsRule>, List<DomainDnsRule>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current

    val mergedInitialDomains = remember(initialDomainRules, legacyCustomDomains) {
        val byDomain = LinkedHashMap<String, DomainDnsRule>()
        for (rule in initialDomainRules) {
            byDomain[rule.domain] = rule
        }
        for (legacy in legacyCustomDomains) {
            val norm = GameAppDnsCatalog.normalizeDomainHost(legacy) ?: continue
            if (!byDomain.containsKey(norm)) {
                byDomain[norm] = DomainDnsRule(norm, MasquePreferences.DNS_PRESET_AUTO)
            }
        }
        byDomain.values.toList()
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var draftAppRules by remember { mutableStateOf(initialAppRules) }
    var draftDomainRules by remember { mutableStateOf(mergedInitialDomains) }

    var searchQuery by remember { mutableStateOf("") }
    var isLoadingApps by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    val decodedIcons = remember { mutableStateMapOf<String, ImageBitmap>() }
    var expandedAppPkg by remember { mutableStateOf<String?>(null) }
    var isAppNoteExpanded by remember { mutableStateOf(false) }

    var domainDraft by remember { mutableStateOf("") }
    var domainTargetDraft by remember { mutableStateOf(MasquePreferences.DNS_PRESET_GAME_AUTO) }
    var domainCustomEndpointDraft by remember { mutableStateOf("") }
    var domainErrorRes by remember { mutableStateOf<Int?>(null) }
    var expandedRuleDomain by remember { mutableStateOf<String?>(null) }
    var armedDeleteDomain by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val extra = GameAppDnsCatalog.KNOWN_PACKAGES + initialAppRules.map { it.packageName }
            val loaded = loadInstalledAppEntries(context = context, extraPackages = extra)
            withContext(Dispatchers.Main) {
                installedApps = loaded
                isLoadingApps = false
            }
        }
    }

    val appRuleByPkg = remember(draftAppRules) {
        draftAppRules.associateBy { it.packageName.lowercase() }
    }

    val sortedFilteredApps = remember(installedApps, searchQuery, appRuleByPkg) {
        val q = searchQuery.trim().lowercase()
        val matching = if (q.isEmpty()) {
            installedApps
        } else {
            installedApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
        matching.sortedWith(
            compareByDescending<InstalledAppEntry> { appRuleByPkg.containsKey(it.packageName.lowercase()) }
                .thenByDescending { GameAppDnsCatalog.findProfile(it.packageName)?.isGame == true }
                .thenByDescending { GameAppDnsCatalog.findProfile(it.packageName) != null }
                .thenBy { it.label.lowercase() }
        )
    }

    MirrlyModalBottomSheet(
        onDismissRequest = onDismiss,
        maxTabletWidth = 480.dp,
        containerColor = AmoledBackground.copy(alpha = 0.94f),
        scrimColor = AmoledBackground.copy(alpha = 0.65f),
        enableBackdropBlur = true,
        blurRadiusPx = 60
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
        ) {
            MirrlyBottomSheetHeader(
                title = stringResource(R.string.masque_dns_rules_sheet_title),
                subtitle = stringResource(
                    R.string.masque_dns_rules_sheet_sub,
                    draftAppRules.size,
                    draftDomainRules.size
                ),
                onClose = onDismiss
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                // Tab selector: Games & Apps vs Sites & Domains
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0 to stringResource(R.string.masque_dns_rules_tab_apps),
                        1 to stringResource(R.string.masque_dns_rules_tab_domains)
                    ).forEach { (tabIdx, label) ->
                        val isSelected = selectedTab == tabIdx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) vpnColors.primary.copy(alpha = 0.12f)
                                    else Color.Transparent
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) vpnColors.primary.copy(alpha = 0.6f) else AmoledBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .springPress(
                                    onClick = {
                                        if (selectedTab != tabIdx) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedTab = tabIdx
                                            armedDeleteDomain = null
                                            expandedRuleDomain = null
                                            expandedAppPkg = null
                                        }
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) vpnColors.primary else TextMuted,
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (selectedTab == 0) {
                    // Apps & Games tab
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, AmoledBorder),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    cursorBrush = SolidColor(vpnColors.primary),
                                    textStyle = TextStyle(color = TextWhite, fontSize = 13.sp),
                                    modifier = Modifier.weight(1f),
                                    decorationBox = { innerTextField ->
                                        if (searchQuery.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.masque_dns_rules_app_search_hint),
                                                color = TextMuted,
                                                fontSize = 12.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        innerTextField()
                                    }
                                )
                                if (searchQuery.isNotEmpty()) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .springPress(
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    searchQuery = ""
                                                }
                                            )
                                    ) {
                                        MirrlyIcon(
                                            id = R.drawable.ic_close,
                                            contentDescription = stringResource(R.string.vpn_split_tunnel_reset_search),
                                            tint = TextMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }

                        SettingsHelpButton(
                            isExpanded = isAppNoteExpanded,
                            accentColor = vpnColors.primary,
                            onClick = { isAppNoteExpanded = !isAppNoteExpanded }
                        )
                    }

                    SettingsInlineReveal(
                        visible = isAppNoteExpanded,
                        description = stringResource(R.string.masque_dns_rules_app_note),
                        accentColor = vpnColors.primary
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    if (isLoadingApps) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = vpnColors.primary, strokeWidth = 2.dp)
                        }
                    } else if (sortedFilteredApps.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.masque_dns_rules_empty_apps),
                                color = TextMuted,
                                fontSize = 12.5.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = 330.dp)
                                .fadingEdges(topFadeHeight = 10.dp, bottomFadeHeight = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            items(sortedFilteredApps.size, key = { sortedFilteredApps[it].packageName }) { idx ->
                                val appEntry = sortedFilteredApps[idx]
                                val keyLower = appEntry.packageName.lowercase()
                                val existingRule = appRuleByPkg[keyLower]
                                val profile = GameAppDnsCatalog.findProfile(appEntry.packageName)
                                val isExpanded = expandedAppPkg == appEntry.packageName

                                if (appEntry.icon != null && !decodedIcons.containsKey(appEntry.packageName)) {
                                    LaunchedEffect(appEntry.packageName) {
                                        val rendered = withContext(Dispatchers.IO) {
                                            renderBoundedAppIcon(appEntry.icon)
                                        }
                                        if (rendered != null) {
                                            decodedIcons[appEntry.packageName] = rendered
                                        }
                                    }
                                }

                                val iconBitmap = decodedIcons[appEntry.packageName]
                                val effectiveCount = ((profile?.domains.orEmpty()) +
                                    (existingRule?.customDomains.orEmpty())).distinct().size

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (existingRule != null) vpnColors.primary.copy(alpha = 0.06f)
                                            else Color.Transparent
                                        )
                                        .border(
                                            1.dp,
                                            if (isExpanded || existingRule != null) {
                                                vpnColors.primary.copy(alpha = 0.38f)
                                            } else {
                                                AmoledBorder.copy(alpha = 0.5f)
                                            },
                                            RoundedCornerShape(10.dp)
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .springPress(
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    expandedAppPkg = if (isExpanded) null else appEntry.packageName
                                                }
                                            )
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        if (iconBitmap != null) {
                                            Image(
                                                bitmap = iconBitmap,
                                                contentDescription = null,
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(AmoledSurfaceHigh),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = appEntry.label.take(1).uppercase(),
                                                    color = TextMuted,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = appEntry.label,
                                                color = TextWhite,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (effectiveCount > 0) {
                                                    stringResource(R.string.masque_dns_rules_app_known_badge, effectiveCount)
                                                } else {
                                                    appEntry.packageName
                                                },
                                                color = TextMuted,
                                                fontSize = 10.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        val targetLabel = if (existingRule != null) {
                                            resolveTargetDisplayLabel(existingRule.dnsTarget)
                                        } else {
                                            stringResource(R.string.masque_dns_rules_target_default)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(7.dp))
                                                .border(
                                                    1.dp,
                                                    if (existingRule != null) {
                                                        vpnColors.primary.copy(alpha = 0.65f)
                                                    } else {
                                                        AmoledBorder
                                                    },
                                                    RoundedCornerShape(7.dp)
                                                )
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = targetLabel,
                                                color = if (existingRule != null) vpnColors.primary else TextMuted,
                                                fontSize = 10.5.sp,
                                                fontWeight = if (existingRule != null) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = isExpanded,
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut()
                                    ) {
                                        AppRuleInlineEditor(
                                            appEntry = appEntry,
                                            existingRule = existingRule,
                                            catalogDomains = profile?.domains.orEmpty(),
                                            accentColor = vpnColors.primary,
                                            onSelectTarget = { newTarget, customDomains ->
                                                val without = draftAppRules.filterNot {
                                                    it.packageName.equals(appEntry.packageName, ignoreCase = true)
                                                }
                                                draftAppRules = if (newTarget == null) {
                                                    without
                                                } else {
                                                    listOf(
                                                        AppDnsRule(
                                                            packageName = appEntry.packageName,
                                                            appLabel = appEntry.label,
                                                            dnsTarget = newTarget,
                                                            customDomains = customDomains
                                                        )
                                                    ) + without
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Sites & Domains tab
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val commitDomainRule = {
                            val normDomain = GameAppDnsCatalog.normalizeDomainHost(domainDraft)
                            val effectiveTarget = if (domainTargetDraft == MasquePreferences.DNS_PRESET_CUSTOM) {
                                domainCustomEndpointDraft.trim()
                            } else {
                                domainTargetDraft
                            }
                            when {
                                normDomain == null -> {
                                    domainErrorRes = R.string.masque_dns_rules_invalid_domain
                                }
                                domainTargetDraft == MasquePreferences.DNS_PRESET_CUSTOM &&
                                    !GameAppDnsCatalog.isValidCustomEndpoint(effectiveTarget) -> {
                                    domainErrorRes = R.string.masque_dns_rules_invalid_endpoint
                                }
                                else -> {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    domainErrorRes = null
                                    draftDomainRules = listOf(
                                        DomainDnsRule(domain = normDomain, dnsTarget = effectiveTarget)
                                    ) + draftDomainRules.filterNot { it.domain == normDomain }
                                    domainDraft = ""
                                    armedDeleteDomain = null
                                    focusManager.clearFocus()
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (domainDraft.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.masque_dns_domain_hint),
                                        color = TextMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = domainDraft,
                                    onValueChange = {
                                        domainDraft = it
                                        domainErrorRes = null
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = TextWhite,
                                        fontSize = 12.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    cursorBrush = SolidColor(vpnColors.primary),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { commitDomainRule() }),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .border(
                                        1.dp,
                                        vpnColors.primary.copy(alpha = 0.65f),
                                        RoundedCornerShape(9.dp)
                                    )
                                    .springPress(onClick = commitDomainRule)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.masque_dns_domain_add),
                                    color = vpnColors.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }

                        DnsTargetChipGrid(
                            selectedTarget = domainTargetDraft,
                            includeDefaultClear = false,
                            accentColor = vpnColors.primary,
                            onSelect = { target ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                domainTargetDraft = target
                                domainErrorRes = null
                            }
                        )

                        AnimatedVisibility(
                            visible = domainTargetDraft == MasquePreferences.DNS_PRESET_CUSTOM,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (domainCustomEndpointDraft.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.masque_dns_rules_custom_endpoint_hint),
                                        color = TextMuted,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = domainCustomEndpointDraft,
                                    onValueChange = {
                                        domainCustomEndpointDraft = it
                                        domainErrorRes = null
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = TextWhite,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    cursorBrush = SolidColor(vpnColors.primary),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { commitDomainRule() }),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        if (domainErrorRes != null) {
                            Text(
                                text = stringResource(domainErrorRes!!),
                                color = Color(0xFFFF8A80),
                                fontSize = 11.sp
                            )
                        }

                        if (draftDomainRules.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.masque_dns_rules_empty_domains),
                                    color = TextMuted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .heightIn(max = 260.dp)
                                    .fadingEdges(topFadeHeight = 8.dp, bottomFadeHeight = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                items(draftDomainRules.size, key = { draftDomainRules[it].domain }) { idx ->
                                    val rule = draftDomainRules[idx]
                                    val isArmed = armedDeleteDomain == rule.domain
                                    val isExpanded = expandedRuleDomain == rule.domain
                                    val deleteTint = Color(0xFFFF1744)

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(9.dp))
                                            .border(
                                                1.dp,
                                                if (isExpanded) vpnColors.primary.copy(alpha = 0.45f)
                                                else AmoledBorder.copy(alpha = 0.6f),
                                                RoundedCornerShape(9.dp)
                                            )
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .springPress(
                                                    onClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        armedDeleteDomain = null
                                                        expandedRuleDomain = if (isExpanded) null else rule.domain
                                                    }
                                                ),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = rule.domain,
                                                    color = TextWhite,
                                                    fontSize = 12.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = resolveTargetDisplayLabel(rule.dnsTarget),
                                                    color = vpnColors.primary,
                                                    fontSize = 10.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .border(
                                                        1.dp,
                                                        if (isArmed) deleteTint else AmoledBorder,
                                                        RoundedCornerShape(7.dp)
                                                    )
                                                    .springPress(
                                                        onClick = {
                                                            if (isArmed) {
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                armedDeleteDomain = null
                                                                if (expandedRuleDomain == rule.domain) {
                                                                    expandedRuleDomain = null
                                                                }
                                                                draftDomainRules = draftDomainRules.filterNot {
                                                                    it.domain == rule.domain
                                                                }
                                                            } else {
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                armedDeleteDomain = rule.domain
                                                            }
                                                        }
                                                    )
                                                    .padding(
                                                        horizontal = if (isArmed) 8.dp else 6.dp,
                                                        vertical = 4.dp
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isArmed) {
                                                    Text(
                                                        text = stringResource(R.string.masque_dns_domain_delete_confirm),
                                                        color = deleteTint,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1
                                                    )
                                                } else {
                                                    Icon(
                                                        painter = painterResource(id = R.drawable.ic_trash),
                                                        contentDescription = null,
                                                        tint = TextMuted,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                            }
                                        }

                                        AnimatedVisibility(
                                            visible = isExpanded,
                                            enter = expandVertically() + fadeIn(),
                                            exit = shrinkVertically() + fadeOut()
                                        ) {
                                            val currentChoice = if (GameAppDnsCatalog.isBuiltInTargetId(rule.dnsTarget)) {
                                                rule.dnsTarget
                                            } else {
                                                MasquePreferences.DNS_PRESET_CUSTOM
                                            }
                                            DnsTargetChipGrid(
                                                selectedTarget = currentChoice,
                                                includeDefaultClear = false,
                                                accentColor = vpnColors.primary,
                                                onSelect = { newTarget ->
                                                    if (newTarget != MasquePreferences.DNS_PRESET_CUSTOM) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        draftDomainRules = draftDomainRules.map {
                                                            if (it.domain == rule.domain) it.copy(dnsTarget = newTarget) else it
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            MirrlyActionDock {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = vpnColors.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .springPress(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSave(draftAppRules, draftDomainRules)
                            }
                        )
                ) {
                    Text(
                        text = stringResource(R.string.masque_dns_rules_save),
                        color = Color.Black,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AppRuleInlineEditor(
    appEntry: InstalledAppEntry,
    existingRule: AppDnsRule?,
    catalogDomains: List<String>,
    accentColor: Color,
    onSelectTarget: (target: String?, customDomains: List<String>) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val currentChoice = when {
        existingRule == null -> "default"
        GameAppDnsCatalog.isBuiltInTargetId(existingRule.dnsTarget) -> existingRule.dnsTarget
        else -> MasquePreferences.DNS_PRESET_CUSTOM
    }
    var customEndpoint by remember(appEntry.packageName, existingRule?.dnsTarget) {
        mutableStateOf(
            if (existingRule != null && !GameAppDnsCatalog.isBuiltInTargetId(existingRule.dnsTarget)) {
                existingRule.dnsTarget
            } else {
                ""
            }
        )
    }
    var customDomainsText by remember(appEntry.packageName, existingRule?.customDomains) {
        mutableStateOf(existingRule?.customDomains?.joinToString(", ").orEmpty())
    }
    var customEndpointMode by remember(currentChoice) {
        mutableStateOf(currentChoice == MasquePreferences.DNS_PRESET_CUSTOM)
    }

    val parseCustomDomainsList: (String) -> List<String> = { raw ->
        raw.split(',', ';', ' ')
            .mapNotNull { GameAppDnsCatalog.normalizeDomainHost(it) }
            .distinct()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (catalogDomains.isNotEmpty()) {
            Text(
                text = catalogDomains.take(5).joinToString(" · "),
                color = TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        DnsTargetChipGrid(
            selectedTarget = if (customEndpointMode) MasquePreferences.DNS_PRESET_CUSTOM else currentChoice,
            includeDefaultClear = true,
            accentColor = accentColor,
            onSelect = { target ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val parsedDomains = parseCustomDomainsList(customDomainsText)
                when (target) {
                    "default" -> {
                        customEndpointMode = false
                        onSelectTarget(null, emptyList())
                    }
                    MasquePreferences.DNS_PRESET_CUSTOM -> {
                        customEndpointMode = true
                    }
                    else -> {
                        customEndpointMode = false
                        onSelectTarget(target, parsedDomains)
                    }
                }
            }
        )

        AnimatedVisibility(
            visible = customEndpointMode,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (customEndpoint.isEmpty()) {
                        Text(
                            text = stringResource(R.string.masque_dns_rules_custom_endpoint_hint),
                            color = TextMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = customEndpoint,
                        onValueChange = { customEndpoint = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextWhite,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        cursorBrush = SolidColor(accentColor),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val endpointOk = GameAppDnsCatalog.isValidCustomEndpoint(customEndpoint)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(
                            1.dp,
                            if (endpointOk) accentColor.copy(alpha = 0.65f) else AmoledBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .springPress(
                            enabled = endpointOk,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelectTarget(customEndpoint.trim(), parseCustomDomainsList(customDomainsText))
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.masque_dns_custom_apply),
                        color = if (endpointOk) accentColor else TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Extra domains field (needed for custom/unknown apps, optional for catalog apps)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (customDomainsText.isEmpty()) {
                    Text(
                        text = stringResource(R.string.masque_dns_rules_app_custom_domains_hint),
                        color = TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = customDomainsText,
                    onValueChange = { next ->
                        customDomainsText = next
                        if (existingRule != null) {
                            onSelectTarget(existingRule.dnsTarget, parseCustomDomainsList(next))
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextWhite,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(accentColor),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DnsTargetChipGrid(
    selectedTarget: String,
    includeDefaultClear: Boolean,
    accentColor: Color,
    onSelect: (String) -> Unit
) {
    val options = buildList {
        if (includeDefaultClear) {
            add("default" to stringResource(R.string.masque_dns_rules_target_default))
        }
        add(MasquePreferences.DNS_PRESET_GAME_AUTO to stringResource(R.string.masque_dns_preset_game_auto))
        add(MasquePreferences.DNS_PRESET_NULLSPROXY to stringResource(R.string.masque_dns_preset_nullsproxy))
        add(MasquePreferences.DNS_PRESET_WEBSHIFT to stringResource(R.string.masque_dns_preset_webshift))
        add(MasquePreferences.DNS_PRESET_ASTRACAT to stringResource(R.string.masque_dns_preset_astracat))
        add(MasquePreferences.DNS_PRESET_MALW to stringResource(R.string.masque_dns_preset_malw))
        add(MasquePreferences.DNS_PRESET_DNS_AI to stringResource(R.string.masque_dns_preset_dns_ai))
        add(MasquePreferences.DNS_PRESET_MAGICDNS to stringResource(R.string.masque_dns_preset_magicdns))
        add(MasquePreferences.DNS_TARGET_DIRECT to stringResource(R.string.masque_dns_preset_direct))
        add(MasquePreferences.DNS_PRESET_CUSTOM to stringResource(R.string.masque_dns_preset_custom))
    }

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        options.forEach { (id, label) ->
            val isSelected = selectedTarget.equals(id, ignoreCase = true)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (isSelected) accentColor.copy(alpha = 0.14f) else Color.Transparent)
                    .border(
                        1.dp,
                        if (isSelected) accentColor else AmoledBorder,
                        RoundedCornerShape(7.dp)
                    )
                    .springPress(onClick = { onSelect(id) })
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (isSelected) accentColor else TextWhite.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun resolveTargetDisplayLabel(target: String): String {
    val norm = target.trim().lowercase()
    return when (norm) {
        MasquePreferences.DNS_PRESET_AUTO -> stringResource(R.string.masque_dns_preset_auto)
        MasquePreferences.DNS_PRESET_GAME_AUTO -> stringResource(R.string.masque_dns_preset_game_auto)
        else -> GameAppDnsCatalog.shortTargetDisplayName(norm) ?: target
    }
}
