package neth.iecal.curbox.hardcoded

import neth.iecal.curbox.data.models.NotificationChannelRule

/**
 * What the notification filter lets through when it is turned on for the first time, or when the
 * suggested list is applied again.
 * The idea: people, time and money. Messages, calls and mail from people, things that run on a
 * clock, payments, and rides or orders you are waiting on. Everything else is filtered until
 * allowed. Media controls are never filtered, so music and podcast apps are not on the list.
 */
object NotificationFilterDefaults {

    val ALLOWED_PACKAGES = setOf(
        // Messages and calls
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "org.thoughtcrime.securesms",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.discord",
        "com.beeper.android",
        "com.viber.voip",
        "jp.naver.line.android",
        "com.kakao.talk",
        "com.tencent.mm",
        "com.pinger.textfree",
        "com.google.android.apps.googlevoice",
        "com.google.android.apps.dynamite",
        "com.google.android.apps.tachyon",
        "com.google.android.apps.meetings",
        "com.microsoft.teams",
        "com.Slack",
        "us.zoom.videomeetings",
        "com.skype.raider",
        "org.jitsi.meet",
        "com.cisco.webex.meetings",
        // Mail
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.yahoo.mobile.client.android.mail",
        "ch.protonmail.android",
        "com.fsck.k9",
        "net.thunderbird.android",
        // Reminders and alarms you set yourself
        "com.google.android.keep",
        "com.google.android.apps.tasks",
        "com.nothing.ntessentialspace",
        "com.todoist",
        "com.ticktick.task",
        "com.microsoft.todos",
        "com.urbandroid.sleep",
        "droom.sleepIfUCan",
        // Rides, orders, travel and parking
        "com.ubercab",
        "com.ubercab.eats",
        "com.ubercab.driver",
        "me.lyft.android",
        "com.dd.doordash",
        "com.grubhub.android",
        "com.instacart.client",
        "com.amazon.mShop.android.shopping",
        "com.shopify.arrive",
        "com.google.android.apps.maps",
        "com.waze",
        "com.spothero.spothero",
        "net.sharewire.parkmobile2",
        "com.paybyphone",
        // Money and sign in
        "com.paypal.android.p2pmobile",
        "com.paypal.merchant.client",
        "com.venmo",
        "com.squareup.cash",
        "com.zellepay.zelle",
        "com.chase.sig.android",
        "com.sofi.mobile",
        "com.syf.mysynchrony",
        "com.konylabs.capitalone",
        "com.wf.wellsfargomobile",
        "com.infonow.bofa",
        "com.citi.citimobile",
        "com.discoverfinancial.mobile",
        "com.americanexpress.android.acctsvcs.us",
        "com.google.android.apps.walletnfcrel",
        "com.azure.authenticator",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.x8bit.bitwarden",
        "com.onepassword.android",
        // Home, safety and the phone itself
        "com.android.settings",
        "com.google.android.apps.safetyhub",
        "com.google.android.apps.adm",
        "com.google.android.apps.chromecast.app",
        "io.homeassistant.companion.android",
        "com.ringapp",
        "com.google.android.apps.docs",
        "com.android.vending",
        "com.samruston.buzzkill"
    )

    /** An app whose package name contains one of these is let through too. */
    val ALLOWED_NAME_PARTS = listOf(
        "dialer", "incallui", "contacts", "messenger", "messaging", "calendar", "clock", "alarm",
        "bank", "parking", "authenticator"
    )

    /**
     * Channel rules added for installed apps. Blocks take ads, tips and status noise out of
     * allowed apps; allows let order, sale and alert channels through from apps that are not.
     */
    val CHANNEL_RULES: List<NotificationChannelRule> = listOf(
        // Allowed apps: the parts that are not people, time or money
        block("com.android.vending", "maintenance-v2", "updates-available", "updates-completed",
            "open-app-reminders", "payments-deals-and-recommendations", "wishlist", "follow-genres",
            "game-streaks", "gaming-streaks-restore", "leagues-updates", "community-posts",
            "your-community", "play-games-sidekick"),
        block("com.google.android.apps.messaging", "bugle_broadcast_receiver_channel"),
        block("com.whatsapp", "chat_history_backup@1"),
        block("com.discord", "social", "reactions", "polls", "guildEventLive", "stageLive",
            "forumThreadCreated", "gaming_low", "other", "voice_activity_low", "missed_messages_low"),
        block("com.google.android.contacts", "GNP_UI_PUSH_NOTIFICATION", "SUGGESTIONS_CHANNEL"),
        block("com.google.android.apps.maps", "116409198_1", "185490034:2", "185490034:4",
            "159764301_1", "195666667_2", "145029960_1", "115957582_1", "174000404_1", "1564_1"),
        block("com.google.android.apps.walletnfcrel", "wallet.za.offers_and_rewards",
            "tapandpay.tips.low", "wallet.za.geofence_notifications"),
        block("com.squareup.cash", "NOTIFICATION_CATEGORY_MARKETING_OFFERS",
            "NOTIFICATION_CATEGORY_MARKETING_EXCLUSIVES", "NOTIFICATION_CATEGORY_MARKETING_CASH_APP_NEWS",
            "NOTIFICATION_CATEGORY_CASH_APP_TAXES", "NOTIFICATION_CATEGORY_BITCOIN_PRICE_ALERTS",
            "NOTIFICATION_CATEGORY_INVESTING_FOLLOWED_STOCK_EARNINGS_REPORTS",
            "NOTIFICATION_CATEGORY_INVESTING_FOLLOWED_STOCK_PRICE_CHANGES",
            "NOTIFICATION_CATEGORY_INVESTING_OWNED_STOCK_EARNINGS_REPORTS",
            "NOTIFICATION_CATEGORY_INVESTING_OWNED_STOCK_PRICE_CHANGES"),
        block("com.sofi.mobile", "com_appboy_default_notification_channel", "invest_stock_market_news_id",
            "invest_stock_market_closing_id", "invest_stock_price_change_id", "invest_52_week_high_low_id",
            "invest_social_notifications_id", "member_benefits_points_earned_id",
            "member_benefits_points_redeemed_id", "money_weekly_spending_summary_id"),
        block("com.venmo", "com_appboy_default_notification_channel"),
        block("com.paypal.android.p2pmobile", "qualtrics_notification_channel"),
        block("com.ubercab", "messsages_promo_recommend_channels", "reminder_uber_feature_channels",
            "feedback_uber_feature_channels"),
        block("com.ubercab.eats", "eats_marketing_notification_channel_promotion_channels",
            "eats_rewards_notification_channel_rewards_channels", "eats_other_notification_channel_other_channels",
            "eats_eatspass_notification_channel_eatspass_channels", "eats_feedback_notification_channel_feedback_channels"),
        block("com.instacart.client", "sales_promotions"),
        block("com.amazon.mShop.android.shopping", "0"),
        block("com.urbandroid.sleep", "sleepTimeSuggestionChannel", "reteLateAlarmChannel", "backupChannel"),
        block("com.sweak.qralarm.pro", "QRAlarmSetIndicationNotificationChannelId"),
        block("com.google.android.apps.docs", "SCAN_DOWNLOADS", "CONTENT_SYNC_OTHER"),
        block("com.android.settings", "com.android.settings.accessibility.notification.SurveyNotification"),
        block("com.google.android.apps.adm", "surveys_surveys_channel"),
        block("com.google.android.dialer", "phone_feedback"),
        block("com.spothero.spothero", "com.spothero.spothero"),
        // Other apps: only the channels about orders, sales, alerts or things you set up
        allow("com.google.android.googlequicksearchbox", "73"),
        allow("com.dominospizza", "com.dominos.tracker.channel"),
        allow("com.chipotle.ordering", "channel_01"),
        allow("com.ebay.mobile", "orderupdates_39", "selling_19"),
        allow("com.etsy.android", "orders", "convos"),
        allow("com.etsy.butter.sell_on_etsy", "sold_order", "convo"),
        allow("com.depop", "com_depop_messaging_notification_channel", "com_depop_sales_notification_channel"),
        allow("com.fidelity.android", "trade_notifications", "price_triggers"),
        allow("com.beeminder.beeminder", "25"),
        allow("com.arlosoft.macrodroid", "action_notification", "action_notification_high_priority"),
        allow("chipolo.net.v3", "010_essential_alerts", "064_out_of_range_alerts", "070_ring_your_phone")
    ).flatten()

    fun isAllowedByDefault(packageName: String): Boolean {
        if (packageName in ALLOWED_PACKAGES) return true
        val name = packageName.lowercase()
        return ALLOWED_NAME_PARTS.any { it in name }
    }

    private fun block(packageName: String, vararg channelIds: String) =
        channelIds.map { NotificationChannelRule(packageName, it, allow = false) }

    private fun allow(packageName: String, vararg channelIds: String) =
        channelIds.map { NotificationChannelRule(packageName, it, allow = true) }
}
