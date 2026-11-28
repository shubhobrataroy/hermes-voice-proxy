package dev.hermesvoice.ui.onboarding

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hermesvoice.models.ModelPhase
import dev.hermesvoice.models.ModelStatus
import dev.hermesvoice.models.finder.FinderLanguage
import dev.hermesvoice.models.finder.languageName
import dev.hermesvoice.models.finder.mainLanguages
import dev.hermesvoice.models.finder.moreLanguages
import dev.hermesvoice.onboarding.OnboardingStep
import dev.hermesvoice.onboarding.VoiceSetupPlan
import dev.hermesvoice.platform.PermissionKind
import dev.hermesvoice.platform.PermissionStatus
import dev.hermesvoice.resources.*
import dev.hermesvoice.servers.DiscoveredServer
import dev.hermesvoice.ui.components.AppIconView
import dev.hermesvoice.ui.components.AppIcons
import dev.hermesvoice.ui.components.AppSwitch
import dev.hermesvoice.ui.components.PrimaryButton
import dev.hermesvoice.ui.components.SecondaryButton
import dev.hermesvoice.ui.components.cardShadow
import dev.hermesvoice.ui.finder.ChoiceChip
import dev.hermesvoice.ui.finder.IconDisc
import dev.hermesvoice.ui.finder.finderCaption
import dev.hermesvoice.ui.finder.finderLabel
import dev.hermesvoice.ui.theme.AppColors
import dev.hermesvoice.ui.theme.AppIconStroke
import dev.hermesvoice.ui.theme.AppSizes
import dev.hermesvoice.ui.theme.AppSpacing
import dev.hermesvoice.ui.theme.AppText
import dev.hermesvoice.ui.theme.jetBrainsMonoFamily
import dev.hermesvoice.ui.theme.notoBengaliFamily
import org.jetbrains.compose.resources.stringResource

// ------------------------------------------------------------------ shared bits

/** An accent text link, at least 44 dp tall. */
@Composable
internal fun LinkButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    Box(
        modifier = modifier
            .heightIn(min = AppSizes.actionPillTapHeight)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = finderLabel(15).copy(color = AppColors.onAccentSoft), textAlign = TextAlign.Center)
    }
}

/** A pill button inside a card: dark ([primary]) or outlined, 44 dp tall. */
@Composable
internal fun CardButton(
    label: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    accent: Boolean = false,
    busy: Boolean = false,
    height: Dp = AppSizes.cardButtonHeight,
    description: String = label,
    bangla: Boolean = false,
) {
    val enabled = onClick != null && !busy
    val bengali = if (bangla) notoBengaliFamily() else null
    val fill = when {
        accent -> AppColors.accent
        primary -> AppColors.primary
        else -> AppColors.surface
    }
    Box(
        modifier = modifier
            .heightIn(min = height)
            .minimumInteractiveComponentSize()
            .alpha(if (onClick == null && !busy) 0.45f else 1f)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (!enabled) disabled()
            }
            .background(fill, CircleShape)
            .then(if (!primary && !accent) Modifier.border(AppSizes.borderWidth, AppColors.line, CircleShape) else Modifier)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick?.invoke() }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(AppSizes.spinner),
                color = if (primary || accent) AppColors.onPrimary else AppColors.accent,
                strokeWidth = AppSizes.spinnerStroke,
            )
        } else {
            Text(
                label,
                style = finderLabel(14).copy(
                    color = if (primary || accent) AppColors.onPrimary else AppColors.text,
                    fontFamily = bengali ?: finderLabel(14).fontFamily,
                ),
                maxLines = 2,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A chip label: the native name, then the English name ("বাংলা Bangla"). */
private fun languageLabel(lang: FinderLanguage) = if (lang.native != null) "${lang.native} ${lang.name}" else lang.name

// ---------------------------------------------------------------------- welcome

/** Step 1 (design/OnboardWelcome.dc.html). */
@Composable
internal fun WelcomeStep(
    appLanguage: String?,
    onToggleLanguage: () -> Unit,
    onGetStarted: () -> Unit,
    onHaveAddress: () -> Unit,
) {
    Column(Modifier.fillMaxSize().testTag("onboarding-welcome")) {
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, start = AppSpacing.screen, end = AppSpacing.screen),
            horizontalArrangement = Arrangement.End,
        ) {
            LanguagePill(appLanguage, onToggleLanguage)
        }
        OnboardingBody {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                BrandOrb(size = 132.dp)
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val first = stringResource(Res.string.onboarding_welcome_title_1)
                val second = stringResource(Res.string.onboarding_welcome_title_2)
                Text(
                    buildAnnotatedString {
                        append(first)
                        append("\n")
                        withStyle(SpanStyle(color = AppColors.accent)) { append(second) }
                    },
                    style = AppText.h1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                )
                Text(
                    stringResource(Res.string.onboarding_welcome_subtitle),
                    style = AppText.bodyMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OnboardingCard {
                IconPoint(
                    AppIcons.shieldCheck(AppIconStroke.bold), AppColors.deviceSoft, AppColors.device,
                    stringResource(Res.string.onboarding_point_voice_title),
                    stringResource(Res.string.onboarding_point_voice_body),
                )
                IconPoint(
                    AppIcons.server(AppIconStroke.bold), AppColors.accentSoft, AppColors.onAccentSoft,
                    stringResource(Res.string.onboarding_point_server_title),
                    stringResource(Res.string.onboarding_point_server_body),
                )
                IconPoint(
                    AppIcons.wifiOff(AppIconStroke.bold), AppColors.surface2, AppColors.subtle,
                    stringResource(Res.string.onboarding_point_offline_title),
                    stringResource(Res.string.onboarding_point_offline_body),
                )
            }
        }
        OnboardingBottom {
            PrimaryButton(
                stringResource(Res.string.onboarding_get_started),
                onPressed = onGetStarted,
                trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                modifier = Modifier.testTag("onboarding-get-started"),
            )
            LinkButton(stringResource(Res.string.onboarding_have_address), onHaveAddress, tag = "onboarding-have-address")
        }
    }
}

/** "English · বাংলা": switches the app language between the two. */
@Composable
private fun LanguagePill(current: String?, onToggle: () -> Unit) {
    val bangla = current?.startsWith("bn") == true
    val name = if (bangla) "বাংলা" else "English"
    val description = stringResource(Res.string.onboarding_language_cd, name)
    val bengali = notoBengaliFamily()
    Row(
        modifier = Modifier
            .heightIn(min = AppSizes.actionPillTapHeight)
            .testTag("onboarding-language")
            .semantics(mergeDescendants = true) { contentDescription = description }
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .height(40.dp)
                .cardShadow(CircleShape, AppSizes.buttonElevation)
                .background(AppColors.surface, CircleShape)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = if (bangla) AppColors.muted else AppColors.text, fontWeight = if (bangla) FontWeight.Medium else FontWeight.SemiBold)) {
                        append("English")
                    }
                    append(" · ")
                    withStyle(
                        SpanStyle(
                            fontFamily = bengali,
                            color = if (bangla) AppColors.text else AppColors.muted,
                            fontWeight = if (bangla) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                    ) { append("বাংলা") }
                },
                style = finderLabel(13),
            )
            Spacer(Modifier.width(6.dp))
            AppIconView(AppIcons.chevronDown(AppIconStroke.bold), size = 14.dp, color = AppColors.text)
        }
    }
}

// -------------------------------------------------------------------------- how

/** Step 2 (design/OnboardHow.dc.html): phone listens → Hermes thinks → phone speaks. */
@Composable
internal fun HowStep(onBack: () -> Unit, onSkip: () -> Unit, onContinue: () -> Unit) {
    OnboardingScaffold(
        step = OnboardingStep.how,
        onBack = onBack,
        onSkip = onSkip,
        bottom = {
            PrimaryButton(
                stringResource(Res.string.onboarding_continue),
                onPressed = onContinue,
                trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                modifier = Modifier.testTag("onboarding-continue"),
            )
        },
    ) {
        OnboardingTitle(stringResource(Res.string.onboarding_how_title), stringResource(Res.string.onboarding_how_subtitle))
        val routeDescription = stringResource(Res.string.onboarding_how_route_cd)
        Box(Modifier.fillMaxWidth().semantics { contentDescription = routeDescription }) {
            // The line that joins the three steps, teal (phone) through indigo (server).
            Box(Modifier.matchParentSize().padding(start = 39.dp, top = 40.dp, bottom = 40.dp)) {
                Box(
                    Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(Brush.verticalGradient(listOf(AppColors.device, AppColors.accent, AppColors.device))),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                RouteCard(
                    overline = stringResource(Res.string.onboarding_how_phone),
                    phone = true,
                    title = stringResource(Res.string.onboarding_how_listen_title),
                    body = stringResource(Res.string.onboarding_how_listen_body),
                    icon = AppIcons.mic(AppIconStroke.bold),
                )
                RoutePill("text →")
                RouteCard(
                    overline = stringResource(Res.string.onboarding_how_server),
                    phone = false,
                    title = stringResource(Res.string.onboarding_how_think_title),
                    body = stringResource(Res.string.onboarding_how_think_body),
                    icon = AppIcons.server(AppIconStroke.bold),
                )
                RoutePill("← text")
                RouteCard(
                    overline = stringResource(Res.string.onboarding_how_phone),
                    phone = true,
                    title = stringResource(Res.string.onboarding_how_speak_title),
                    body = stringResource(Res.string.onboarding_how_speak_body),
                    icon = AppIcons.speakerLoud(AppIconStroke.bold),
                )
            }
        }
        DeviceNote(stringResource(Res.string.onboarding_how_note))
    }
}

@Composable
private fun RouteCard(overline: String, phone: Boolean, title: String, body: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    OnboardingCard {
        IconPoint(
            icon = icon,
            disc = if (phone) AppColors.deviceSoft else AppColors.accent,
            tint = if (phone) AppColors.device else AppColors.onPrimary,
            title = title,
            body = body,
            discSize = 48,
            overline = {
                Text(
                    overline.uppercase(),
                    style = AppText.tag.copy(
                        fontSize = 11.sp,
                        letterSpacing = 0.6.sp,
                        color = if (phone) AppColors.onDeviceSoft else AppColors.onAccentSoft,
                    ),
                )
            },
        )
    }
}

@Composable
private fun RoutePill(text: String) {
    Text(
        text,
        style = AppText.mono(12.sp, AppColors.subtle),
        modifier = Modifier
            .semantics { contentDescription = "" }
            .background(AppColors.surface, RoundedCornerShape(12.dp))
            .border(AppSizes.borderWidth, AppColors.chipLine, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** A teal note with a shield: something that stays on the phone. */
@Composable
private fun DeviceNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(AppColors.deviceSoft, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AppIconView(AppIcons.shieldCheck(AppIconStroke.bold), size = 18.dp, color = AppColors.onDeviceSoft)
        Spacer(Modifier.width(10.dp))
        Text(text, style = finderCaption(13).copy(color = AppColors.onDeviceSoftBody))
    }
}

// ------------------------------------------------------------------ permissions

/** Step 3 (design/OnboardPermissions.dc.html). Only the cards that apply here are shown. */
@Composable
internal fun PermissionsStep(
    cards: List<PermissionKind>,
    statuses: Map<PermissionKind, PermissionStatus>,
    notificationsDeclined: Boolean,
    onRequest: (PermissionKind) -> Unit,
    onOpenSettings: () -> Unit,
    onDeclineNotifications: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onContinue: () -> Unit,
) {
    OnboardingScaffold(
        step = OnboardingStep.permissions,
        onBack = onBack,
        onSkip = onSkip,
        bottom = {
            PrimaryButton(
                stringResource(Res.string.onboarding_continue),
                onPressed = onContinue,
                trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                modifier = Modifier.testTag("onboarding-continue"),
            )
        },
    ) {
        OnboardingTitle(
            stringResource(Res.string.onboarding_permissions_title),
            stringResource(Res.string.onboarding_permissions_subtitle),
        )
        if (cards.isEmpty()) {
            Text(stringResource(Res.string.onboarding_permissions_none), style = AppText.bodyMuted)
        }
        for (kind in cards) {
            PermissionCard(
                kind = kind,
                status = statuses[kind] ?: PermissionStatus.notAsked,
                declined = kind == PermissionKind.notifications && notificationsDeclined,
                onRequest = { onRequest(kind) },
                onOpenSettings = onOpenSettings,
                onDecline = onDeclineNotifications,
            )
        }
        Text(stringResource(Res.string.onboarding_permissions_footnote), style = finderCaption(13))
    }
}

@Composable
private fun PermissionCard(
    kind: PermissionKind,
    status: PermissionStatus,
    declined: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
    onDecline: () -> Unit,
) {
    val required = kind == PermissionKind.microphone
    val (icon, disc, tint) = when (kind) {
        PermissionKind.microphone -> Triple(AppIcons.mic(AppIconStroke.bold), AppColors.deviceSoft, AppColors.device)
        PermissionKind.nearbyDevices -> Triple(AppIcons.wifi(AppIconStroke.bold), AppColors.accentSoft, AppColors.onAccentSoft)
        PermissionKind.notifications -> Triple(AppIcons.bell(AppIconStroke.bold), AppColors.surface2, AppColors.subtle)
    }
    val title = stringResource(
        when (kind) {
            PermissionKind.microphone -> Res.string.onboarding_mic_title
            PermissionKind.nearbyDevices -> Res.string.onboarding_nearby_title
            PermissionKind.notifications -> Res.string.onboarding_notifications_title
        },
    )
    val why = stringResource(
        when (kind) {
            PermissionKind.microphone -> Res.string.onboarding_mic_why
            PermissionKind.nearbyDevices -> Res.string.onboarding_nearby_why
            PermissionKind.notifications -> Res.string.onboarding_notifications_why
        },
    )
    OnboardingCard(Modifier.testTag("permission-${kind.name}")) {
        IconPoint(
            icon = icon,
            disc = disc,
            tint = tint,
            title = title,
            body = why,
            trailing = {
                if (required) {
                    Badge(stringResource(Res.string.onboarding_badge_needed), AppColors.onAccentSoft, AppColors.accentSoft)
                } else {
                    Badge(stringResource(Res.string.onboarding_badge_optional), AppColors.subtle, AppColors.surface2)
                }
            },
        )
        when {
            status == PermissionStatus.granted -> AllowedRow()
            status == PermissionStatus.permanentlyDenied -> {
                val note = when (kind) {
                    PermissionKind.microphone -> Res.string.onboarding_mic_blocked
                    else -> Res.string.onboarding_nearby_blocked
                }
                Text(stringResource(note), style = finderCaption(13).copy(color = AppColors.onWarningSoft), modifier = Modifier.liveNote())
                CardButton(
                    stringResource(Res.string.onboarding_open_settings),
                    onOpenSettings,
                    Modifier.fillMaxWidth().testTag("permission-${kind.name}-settings"),
                    primary = false,
                )
            }
            declined -> Text(
                stringResource(Res.string.onboarding_notifications_skipped),
                style = finderCaption(13),
                modifier = Modifier.liveNote(),
            )
            else -> {
                if (status == PermissionStatus.denied && kind == PermissionKind.microphone) {
                    Text(
                        stringResource(Res.string.onboarding_mic_denied),
                        style = finderCaption(13).copy(color = AppColors.onWarningSoft),
                        modifier = Modifier.liveNote(),
                    )
                }
                val allow = stringResource(
                    if (status == PermissionStatus.denied) Res.string.onboarding_try_again else Res.string.onboarding_allow,
                )
                if (kind == PermissionKind.notifications) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardButton(
                            stringResource(Res.string.onboarding_not_now),
                            onDecline,
                            Modifier.weight(1f).testTag("permission-${kind.name}-not-now"),
                            primary = false,
                        )
                        CardButton(allow, onRequest, Modifier.weight(1f).testTag("permission-${kind.name}-allow"), description = "$allow $title")
                    }
                } else {
                    CardButton(allow, onRequest, Modifier.fillMaxWidth().testTag("permission-${kind.name}-allow"), description = "$allow $title")
                }
            }
        }
    }
}

private fun Modifier.liveNote(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

@Composable
private fun AllowedRow() {
    val label = stringResource(Res.string.onboarding_allowed)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(AppSizes.cardButtonHeight)
            .background(AppColors.deviceSoft, CircleShape)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconView(AppIcons.check(2.6f), size = 16.dp, color = AppColors.onDeviceSoft)
        Spacer(Modifier.width(6.dp))
        Text(label, style = finderLabel(14).copy(color = AppColors.onDeviceSoft))
    }
}

// ----------------------------------------------------------------------- server

/** What a found server's row shows while it is being tried. */
data class ServerRowState(val busy: Boolean = false, val error: String? = null)

/** Step 4 (design/OnboardServer.dc.html). */
@Composable
internal fun ServerStep(
    wifiName: String?,
    found: List<DiscoveredServer>,
    searching: Boolean,
    rows: Map<String, ServerRowState>,
    onConnect: (DiscoveredServer) -> Unit,
    onSearchAgain: () -> Unit,
    onEnterAddress: () -> Unit,
    onPhoneOnly: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    OnboardingScaffold(
        step = OnboardingStep.server,
        onBack = onBack,
        onSkip = onSkip,
        bottom = {
            LinkButton(
                stringResource(Res.string.onboarding_phone_only),
                onPhoneOnly,
                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                tag = "onboarding-phone-only",
            )
        },
    ) {
        OnboardingTitle(stringResource(Res.string.onboarding_server_title), stringResource(Res.string.onboarding_server_subtitle))
        val network = wifiName ?: stringResource(Res.string.onboarding_your_wifi)
        OnboardingCard(Modifier.testTag("onboarding-scan")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Radar(searching = searching, found = found.size, modifier = Modifier.size(104.dp))
                Spacer(Modifier.width(16.dp))
                Column(
                    Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        stringResource(if (searching) Res.string.onboarding_scan_searching else Res.string.onboarding_scan_finished),
                        style = finderLabel(15),
                    )
                    Text(
                        if (!searching && found.isEmpty()) {
                            stringResource(Res.string.onboarding_scan_none, network)
                        } else {
                            stringResource(Res.string.onboarding_scan_status, network, found.size)
                        },
                        style = finderCaption(13),
                        modifier = Modifier.testTag("onboarding-scan-status"),
                    )
                    if (!searching) {
                        LinkButton(stringResource(Res.string.onboarding_scan_again), onSearchAgain, tag = "onboarding-scan-again")
                    }
                }
            }
        }
        val listDescription = stringResource(Res.string.onboarding_servers_found_cd)
        Column(Modifier.semantics { contentDescription = listDescription }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            found.forEachIndexed { index, server ->
                FoundServerRow(server, primary = index == 0, state = rows[server.baseUrl] ?: ServerRowState(), onConnect = { onConnect(server) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(1.dp).background(AppColors.track))
            Text(stringResource(Res.string.onboarding_or), style = finderLabel(12).copy(color = AppColors.muted), modifier = Modifier.padding(horizontal = 10.dp))
            Box(Modifier.weight(1f).height(1.dp).background(AppColors.track))
        }
        SecondaryButton(
            stringResource(Res.string.onboarding_enter_address),
            onPressed = onEnterAddress,
            height = 52.dp,
            modifier = Modifier.testTag("onboarding-enter-address"),
        )
    }
}

@Composable
private fun FoundServerRow(server: DiscoveredServer, primary: Boolean, state: ServerRowState, onConnect: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("found-${server.baseUrl}")
            .cardShadow(shape)
            .background(AppColors.surface, shape)
            .padding(start = 14.dp, top = 10.dp, end = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconDisc(AppIcons.server(AppIconStroke.bold), AppColors.accentSoft, AppColors.onAccentSoft, size = 36, glyph = 16)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(server.name, style = finderLabel(15), maxLines = 2)
                Text(
                    server.baseUrl.substringAfter("://"),
                    style = AppText.mono(12.sp, AppColors.muted),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            CardButton(
                stringResource(Res.string.onboarding_connect),
                onConnect,
                Modifier.widthIn(min = 96.dp).testTag("found-connect-${server.baseUrl}"),
                primary = false,
                accent = primary,
                busy = state.busy,
                height = 40.dp,
                description = stringResource(Res.string.onboarding_connect_cd, server.name),
            )
        }
        if (state.error != null) {
            Text(
                state.error,
                style = finderCaption(13).copy(color = AppColors.onDangerSoft),
                modifier = Modifier.liveNote().testTag("found-error-${server.baseUrl}"),
            )
        }
    }
}

/** Three rings, a sweep that turns while [searching], and a dot per server found (up to 3). */
@Composable
private fun Radar(searching: Boolean, found: Int, modifier: Modifier = Modifier) {
    val angle = if (searching) {
        val spin = rememberInfiniteTransition()
        val a by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart))
        a
    } else {
        60f
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2
            val ring = Stroke(width = 1.5.dp.toPx())
            for (f in listOf(0.93f, 0.63f, 0.33f)) drawCircle(AppColors.lineDashed, radius = r * f, center = c, style = ring)
            drawCircle(AppColors.device, radius = r * 0.1f, center = c)
            val dots = listOf(Offset(0.53f, -0.5f), Offset(-0.43f, 0.47f), Offset(0.55f, 0.35f))
            dots.take(found.coerceAtMost(3)).forEach { d ->
                drawCircle(AppColors.accent, radius = r * 0.085f, center = Offset(c.x + d.x * r, c.y + d.y * r))
            }
        }
        if (searching || found > 0) {
            Canvas(Modifier.fillMaxSize().rotate(angle)) {
                val r = size.minDimension / 2 * 0.93f
                drawArc(
                    color = AppColors.accent.copy(alpha = 0.14f),
                    startAngle = -90f,
                    sweepAngle = 60f,
                    useCenter = true,
                    topLeft = Offset(size.width / 2 - r, size.height / 2 - r),
                    size = Size(r * 2, r * 2),
                )
            }
        }
    }
}

// ------------------------------------------------------------------------ voice

/** Step 5 (design/OnboardVoice.dc.html). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceStep(
    languages: List<String>,
    showMore: Boolean,
    plan: VoiceSetupPlan,
    phoneOnly: Boolean,
    wifiOnly: Boolean,
    formatBytes: (Long) -> String,
    onToggleLanguage: (String) -> Unit,
    onToggleMore: () -> Unit,
    onWifiOnly: (Boolean) -> Unit,
    onHelpChoose: () -> Unit,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    val bytes = plan.downloadBytes
    OnboardingScaffold(
        step = OnboardingStep.voice,
        onBack = onBack,
        onSkip = onSkip,
        bottom = {
            if (plan.runsModels) {
                PrimaryButton(
                    if (bytes > 0) stringResource(Res.string.onboarding_download, formatBytes(bytes)) else stringResource(Res.string.onboarding_use_these),
                    onPressed = onDownload,
                    modifier = Modifier.testTag("onboarding-download"),
                )
                LinkButton(
                    stringResource(if (phoneOnly) Res.string.onboarding_later else Res.string.onboarding_later_server),
                    onLater,
                    tag = "onboarding-later",
                )
            } else {
                PrimaryButton(
                    stringResource(Res.string.onboarding_continue),
                    onPressed = onLater,
                    trailingIcon = AppIcons.arrowRight(AppIconStroke.bold),
                    modifier = Modifier.testTag("onboarding-continue"),
                )
            }
        },
    ) {
        OnboardingTitle(stringResource(Res.string.onboarding_voice_title), stringResource(Res.string.onboarding_voice_subtitle))
        val shown = mainLanguages.filter { it.code != "ar" } + if (showMore) moreLanguages + mainLanguages.filter { it.code == "ar" } else emptyList()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (lang in shown) {
                val selected = lang.code in languages
                ChoiceChip(
                    label = languageLabel(lang),
                    selected = selected,
                    modifier = Modifier
                        .testTag("lang-${lang.code}")
                        .toggleable(
                            value = selected,
                            role = Role.Checkbox,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onValueChange = { onToggleLanguage(lang.code) },
                        ),
                )
            }
            ChoiceChip(
                label = stringResource(if (showMore) Res.string.onboarding_fewer else Res.string.onboarding_more),
                selected = false,
                modifier = Modifier
                    .testTag("lang-more")
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleMore,
                    ),
            )
        }
        RecommendationCard(plan, formatBytes, onHelpChoose)
        if (plan.runsModels) {
            val label = stringResource(Res.string.onboarding_wifi_only)
            val shape = RoundedCornerShape(20.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .cardShadow(shape)
                    .background(AppColors.surface, shape)
                    .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = finderLabel(15))
                    Text(stringResource(Res.string.onboarding_wifi_only_caption), style = finderCaption(13))
                }
                AppSwitch(wifiOnly, onWifiOnly, semanticLabel = label, modifier = Modifier.testTag("onboarding-wifi-only"))
            }
        } else {
            Text(stringResource(Res.string.onboarding_models_unsupported), style = finderCaption(13))
        }
    }
}

@Composable
private fun RecommendationCard(plan: VoiceSetupPlan, formatBytes: (Long) -> String, onHelpChoose: () -> Unit) {
    OnboardingCard(Modifier.testTag("onboarding-recommendation"), border = AppColors.accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.onboarding_recommended),
                style = finderLabel(16),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Badge(plan.priority.label, AppColors.onAccentSoft, AppColors.accentSoft)
        }
        val recogniser = plan.recogniser
        JobRow(
            icon = AppIcons.mic(AppIconStroke.bold),
            disc = AppColors.accentSoft,
            tint = AppColors.onAccentSoft,
            job = stringResource(
                when {
                    recogniser == null -> Res.string.onboarding_hears_phone
                    plan.recogniserThinks -> Res.string.onboarding_hears_thinks
                    else -> Res.string.onboarding_hears
                },
            ),
            name = recogniser?.name ?: stringResource(Res.string.onboarding_phone_recogniser),
            size = when {
                recogniser == null -> stringResource(Res.string.onboarding_built_in)
                plan.match?.installed == true -> stringResource(Res.string.onboarding_installed)
                else -> formatBytes(plan.match?.candidate?.downloadBytes ?: recogniser.downloadBytes)
            },
            tag = "job-recogniser",
        )
        for (v in plan.voices) {
            val neural = v.voice != null
            JobRow(
                icon = AppIcons.speakerLoud(AppIconStroke.bold),
                disc = if (neural) AppColors.deviceSoft else AppColors.surface2,
                tint = if (neural) AppColors.device else AppColors.subtle,
                job = stringResource(Res.string.onboarding_speaks, languageName(v.code)),
                name = v.voice?.name ?: stringResource(Res.string.onboarding_phone_voice),
                size = when {
                    v.voice == null -> stringResource(Res.string.onboarding_built_in)
                    v.installed -> stringResource(Res.string.onboarding_installed)
                    else -> formatBytes(v.voice.downloadBytes)
                },
                tag = "job-voice-${v.code}",
            )
        }
        if (plan.runsModels) {
            Row(
                Modifier
                    .heightIn(min = AppSizes.actionPillTapHeight)
                    .testTag("onboarding-help-choose")
                    .clickable(
                        role = Role.Button,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onHelpChoose,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.onboarding_help_choose), style = finderLabel(14).copy(color = AppColors.onAccentSoft))
                Spacer(Modifier.width(4.dp))
                AppIconView(AppIcons.chevronRight(AppIconStroke.bold), size = 14.dp, color = AppColors.onAccentSoft)
            }
        }
    }
}

@Composable
private fun JobRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    disc: androidx.compose.ui.graphics.Color,
    tint: androidx.compose.ui.graphics.Color,
    job: String,
    name: String,
    size: String,
    tag: String,
) {
    Row(Modifier.testTag(tag).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        IconDisc(icon, disc, tint, size = 32, glyph = 15)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(job, style = finderCaption(12))
            Text(name, style = finderLabel(15))
        }
        Spacer(Modifier.width(8.dp))
        Text(size, style = AppText.mono(12.sp, AppColors.subtle))
    }
}

// ------------------------------------------------------------------------ ready

/** One model queued during onboarding, as the Ready card shows it. */
data class ReadyDownload(val name: String, val status: ModelStatus?)

/** Step 6 (design/OnboardReady.dc.html). */
@Composable
internal fun ReadyStep(
    downloads: List<ReadyDownload>,
    serverName: String?,
    canTalk: Boolean,
    blockedReason: String?,
    suggestions: List<String>,
    formatBytes: (Long) -> String,
    onSuggestion: (String) -> Unit,
    onStartTalking: () -> Unit,
    onGoToApp: () -> Unit,
    onBack: () -> Unit,
) {
    OnboardingScaffold(
        step = OnboardingStep.ready,
        onBack = onBack,
        onSkip = null,
        bottom = {
            if (blockedReason != null) {
                Text(
                    blockedReason,
                    style = finderCaption(13),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).liveNote().testTag("onboarding-blocked"),
                )
            }
            PrimaryButton(
                stringResource(Res.string.onboarding_start_talking),
                onPressed = if (canTalk) onStartTalking else null,
                modifier = Modifier.testTag("onboarding-start-talking"),
            )
            if (!canTalk) LinkButton(stringResource(Res.string.onboarding_go_to_app), onGoToApp, tag = "onboarding-go-to-app")
        },
    ) {
        Text(
            stringResource(Res.string.onboarding_ready_title),
            style = AppText.screenTitle,
            modifier = Modifier.semantics { heading() },
        )
        val current = downloads.firstOrNull { it.status?.phase != ModelPhase.installed } ?: downloads.lastOrNull()
        if (current != null) DownloadCard(current, serverName, formatBytes)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BrandOrb(size = 96.dp)
            Text(stringResource(Res.string.onboarding_say_hello), style = AppText.screenTitle, textAlign = TextAlign.Center)
            Text(
                if (serverName != null) stringResource(Res.string.onboarding_connected_to, serverName) else stringResource(Res.string.onboarding_try_these),
                style = AppText.bodyMuted,
                textAlign = TextAlign.Center,
            )
            suggestions.forEachIndexed { i, text ->
                CardButton(
                    label = "“$text”",
                    onClick = if (canTalk) ({ onSuggestion(text) }) else null,
                    modifier = Modifier.testTag("suggestion-$i"),
                    primary = false,
                    description = text,
                    // The Bangla suggestion is drawn in the Bangla face.
                    bangla = text.any { it in 'ঀ'..'৿' },
                )
            }
        }
    }
}

@Composable
private fun DownloadCard(item: ReadyDownload, serverName: String?, formatBytes: (Long) -> String) {
    val status = item.status
    val done = status?.phase == ModelPhase.installed
    OnboardingCard(Modifier.testTag("onboarding-download-card")) {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (done) stringResource(Res.string.onboarding_download_ready, item.name) else stringResource(Res.string.onboarding_downloading, item.name),
                style = finderLabel(15),
            )
            if (!done && status != null && status.totalBytes > 0) {
                val percent = (status.progress * 100).toInt()
                Text(
                    stringResource(
                        Res.string.onboarding_download_progress,
                        "$percent%",
                        formatBytes(status.receivedBytes),
                        formatBytes(status.totalBytes),
                    ),
                    style = AppText.mono(12.sp, AppColors.subtle),
                )
            } else if (!done) {
                Text(stringResource(Res.string.onboarding_download_waiting), style = finderCaption(13))
            }
        }
        Box(Modifier.fillMaxWidth().height(6.dp).background(AppColors.track, CircleShape)) {
            Box(
                Modifier
                    .fillMaxWidth(if (done) 1f else (status?.progress ?: 0.0).toFloat().coerceIn(0f, 1f))
                    .height(6.dp)
                    .background(AppColors.accent, CircleShape),
            )
        }
        if (!done && serverName != null) {
            Text(stringResource(Res.string.onboarding_talk_now_server, serverName), style = finderCaption(13))
        }
    }
}
