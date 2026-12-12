"""Check the unified Compose entry points without building the Android app."""

import re
import unittest
from pathlib import Path


SOURCE = Path(__file__).resolve().parents[1] / "android/app/src/main/java/com/jancoo2013/extractorlab"


class UnifiedSearchWiring(unittest.TestCase):
    def setUp(self):
        self.activity = (SOURCE / "YoutubeActivity.kt").read_text()
        self.home = (SOURCE / "RecommendationScreens.kt").read_text()
        self.chrome = (SOURCE / "HomeChrome.kt").read_text()
        self.search_bar = self.chrome.split("fun HomeSearchBar(", 1)[1].split("fun HomeIconControl(", 1)[0]
        self.nav = (SOURCE / "LibraryNav.kt").read_text()
        self.library = (SOURCE / "LibraryScreens.kt").read_text()
        self.destinations = (SOURCE / "HomeSearch.kt").read_text()
        self.unified = self.activity.split("private fun UnifiedHomePage(", 1)[1].split(
            "private fun SearchResults(", 1
        )[0]
        self.results = self.activity.split("private fun SearchResults(", 1)[1].split(
            "private fun WatchScreen(", 1
        )[0]

    def test_home_and_results_share_one_field(self):
        self.assertIn("if (destination == Destination.HOME) UnifiedHomePage(", self.activity)
        search_bar = self.search_bar
        self.assertEqual((self.activity + self.home + self.chrome).count("BasicTextField("), 1)
        self.assertEqual(self.activity.count("HomeSearchBar("), 1)
        self.assertIn("draft = search.draft", self.unified)
        self.assertIn("search.edit(it)", self.unified)
        self.assertIn("onSubmit = submit", self.unified)
        self.assertIn("search.submit()", self.unified)
        self.assertIn("value = draft, onValueChange = onEdit", search_bar)
        self.assertIn("KeyboardActions(onSearch = { onSubmit() })", search_bar)
        self.assertIn("expanded = search.expanded", self.unified)
        self.assertIn("onOpen = search::open", self.unified)
        self.assertNotIn("initialGap", self.unified)
        self.assertNotIn("initialGap", search_bar)
        collapsed, expanded = search_bar.split("return@Column", 1)
        self.assertIn("if (!expanded)", collapsed)
        self.assertIn("stringResource(R.string.app_name)", collapsed)
        self.assertIn("onOpen()", collapsed)
        self.assertIn("BasicTextField(", expanded)
        self.assertIn("OutlinedTextFieldDefaults.DecorationBox(", expanded)
        self.assertIn("overflow()", collapsed)
        self.assertIn("overflow()", expanded)
        self.assertIn('onEdit("")', expanded)
        self.assertLess(self.unified.index("HomeSearchBar("), self.unified.index("if (showingResults) SearchResults("))
        self.assertIn("HomeRecommendations(", self.unified)

    def test_explicit_close_and_system_back_restore_recommendations(self):
        self.assertIn("onDismiss = dismissSearch", self.unified)
        self.assertRegex(self.search_bar, r'HomeIconControl\("back",\s*stringResource\(R.string.home_close_search\),\s*onClick = onDismiss\)')
        self.assertRegex(self.activity, r'UnifiedHomePage\([^\n]*\bdismissSearch\)')
        handler = self.activity.split("val dismissSearch: () -> Unit = {", 1)[1].split("val backAction =", 1)[0]
        self.assertIn("keyboard?.hide()", handler)
        self.assertIn("focus.clearFocus()", handler)
        self.assertIn("homeSearch.showRecommendations()", handler)
        self.assertRegex(self.activity, r"HomeBackAction\.SHOW_RECOMMENDATIONS -> \{\s*if \(destination == Destination\.HOME\) dismissSearch\(\)")
        self.assertIn("|| search.expanded -> HomeBackAction.SHOW_RECOMMENDATIONS", self.destinations)
        reset = self.destinations.split("fun showRecommendations() {", 1)[1]
        for operation in ("expanded = false", "inputError = null", "submittedQuery = null", "videos.clear()", "channel.clear()"):
            self.assertIn(operation, reset)
        self.assertIn("val showingResults = search.submittedQuery != null", self.unified)
        self.assertIn('else feedState.SaveableStateProvider("home-feed")', self.unified)

    def test_bottom_navigation_retains_the_three_requested_items(self):
        self.assertNotIn("Destination.SEARCH", self.activity + self.nav + self.library)
        tabs = self.nav.split("fun LibraryNav(", 1)[1].split("fun NavTab(", 1)[0]
        self.assertEqual(tabs.count("NavTab("), 3)
        self.assertEqual(re.findall(r"NavTab\(Destination\.(\w+),\s*selected,\s*navigate,", tabs),
                         ["HOME", "LIBRARY", "SETTINGS"])
        for destination, label in (("HOME", "Главная"), ("LIBRARY", "Библиотека"), ("SETTINGS", "Настройки")):
            self.assertIn(f'{destination}("{label}")', self.destinations)
        self.assertIn("onClick = { navigate(destination) }", self.nav)
        self.assertIn("Text(destination.label,", self.nav)
        self.assertIn("LibraryNav(destination) { next ->", self.activity)
        self.assertIn("navigation.navigate(next)", self.activity)
        self.assertIn("else if (destination == Destination.SETTINGS)", self.activity)
        self.assertIn("items(Destination.libraryEntries,", self.library)
        self.assertIn("Surface(onClick = { navigate(destination) }", self.library)

    def test_channel_card_precedes_videos_and_pagination(self):
        self.assertLess(self.results.index("SearchChannelCard("), self.results.index("items(visibleHits"))
        self.assertIn("pageFooter(searchPages)", self.results)
        self.assertIn("::inspect", self.unified)

    def test_home_recommendation_refresh_is_persistent_on_home(self):
        controls = (SOURCE / "HomeScrollControls.kt").read_text()
        channels = (SOURCE / "ChannelScreens.kt").read_text()
        self.assertNotIn("HomeRefreshButton(", self.activity + channels)
        self.assertIn("pageFooter(browser.videos)", channels)
        self.assertIn("HomeRefreshButton(refreshEnabled", controls)
        self.assertLess(self.home.index("HomeFeedControls("), self.home.index("LazyColumn("))
        click = self.home.split("onRefresh = refreshFeed@{", 1)[1].split("\n        })", 1)[0]
        self.assertIn("refresh++", click)
        self.assertNotRegex(click, r"resetPage\s*\(|list\.(?:requestScrollToItem|scrollToItem|animateScrollToItem)\s*\(")
        self.assertNotRegex(click, r"session\.(?:scrollAnchor\s*=|exposed\.clear\(|capture\s*=)|\blimit\s*=(?!=)")
        self.assertIn("LaunchedEffect(refresh, online, policy)", self.home)
        self.assertIn("refreshRecommendations(library", self.home)
        self.assertNotIn("refreshRecommendations(", self.results)

    def test_home_refresh_resets_only_after_accepted_replacement(self):
        effect = self.home.split("LaunchedEffect(refresh, online, policy) {", 1)[1].split("\n    }", 1)[0]
        code = " ".join(re.sub(r"//.*", "", effect).split())
        self.assertIn("var waiting = manual && replacements == 0 && expected != null && expected.current(library)", code)
        self.assertIn("val initial = if (waiting) checkNotNull(expected).copy(refresh = generation) else local "
                      "if (initial.policy != currentPolicy || !publish(expected, initial)) return@LaunchedEffect "
                      "fun resetPage() { session.scrollAnchor = null session.exposed.clear() "
                      "limit = HOME_REFRESH_PAGE list.requestScrollToItem(0) } "
                      "if (manual && !waiting && retained == null) resetPage()", code)
        self.assertIn("val novelty = homeRefreshNovelty(before, next.feed.rows).replacements "
                      "if (!waiting || novelty > 0) { if (!publish(latest, next)) break "
                      "if (waiting) resetPage() waiting = false }", code)
        # No unconditional reset elsewhere in the refresh effect.
        self.assertEqual(re.findall(r"\bresetPage\s*\(", code), ["resetPage("] * 3)
        self.assertEqual(code.count("list.requestScrollToItem(0)"), 1)

    def test_search_language_preferences_are_in_the_overflow(self):
        self.assertIn("overflow = { LanguagePreferencesButton(library, languagePolicy) }", self.unified)
        self.assertNotIn("LanguagePreferencesButton(", self.results)
        self.assertIn("onClick = toggleLanguages", self.results)
        self.assertIn("VideoCardLayout(item, enabled = true, onChannel = ::openChannel, compact = true)", self.results)

    def test_manual_refresh_is_independent_and_scoped_to_subscriptions(self):
        channels = (SOURCE / "ChannelScreens.kt").read_text()
        channel_page, subscriptions = channels.split("fun SubscriptionsPage(", 1)
        self.assertNotIn("R.string.subscriptions_refresh", channel_page + self.activity)
        self.assertNotIn("browser.videos::refresh", channel_page)
        self.assertIn('HomeIconControl("refresh", stringResource(R.string.subscriptions_refresh)', subscriptions)
        self.assertIn("LaunchedEffect(ids, refreshRequest)", subscriptions)
        self.assertIn("refreshFeed(library, force = request != handledRefresh)", subscriptions)
        self.assertIn("if (!loading && refreshRequest == handledRefresh) refreshRequest++", subscriptions)
        self.assertNotIn("refreshRecommendations(", subscriptions)


if __name__ == "__main__":
    unittest.main()
