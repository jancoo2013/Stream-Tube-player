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
        search_bar = self.chrome.split("fun HomeSearchBar(", 1)[1].split("fun HomeIconControl(", 1)[0]
        self.assertEqual((self.activity + self.home + self.chrome).count("OutlinedTextField("), 1)
        self.assertEqual(self.activity.count("HomeSearchBar("), 1)
        self.assertIn("draft = search.draft", self.unified)
        self.assertIn("search.edit(it)", self.unified)
        self.assertIn("onSubmit = submit", self.unified)
        self.assertIn("search.submit()", self.unified)
        self.assertIn("value = draft, onValueChange = onEdit", search_bar)
        self.assertIn("KeyboardActions(onSearch = { onSubmit() })", search_bar)
        self.assertIn("showBrand = !showingResults", self.unified)
        self.assertIn("val showField = !showBrand ||", search_bar)
        self.assertNotIn("initialGap", self.unified)
        self.assertNotIn("initialGap", search_bar)
        self.assertLess(search_bar.index("BrandMark()"), search_bar.index("OutlinedTextField("))
        self.assertLess(self.unified.index("HomeSearchBar("), self.unified.index("if (showingResults) SearchResults("))
        self.assertIn("HomeRecommendations(", self.unified)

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

    def test_refresh_stays_with_the_visible_content(self):
        self.assertRegex(self.results, r"HomeRefreshButton\([\s\S]*?onClick = \{ if \(!stopped\) search\.refresh\(\) \}")
        self.assertNotIn("refreshRecommendations(", self.results)
        self.assertRegex(self.home, r"HomeRefreshButton\([\s\S]*?onClick = \{[\s\S]*?refresh\+\+")
        self.assertIn("LaunchedEffect(refresh, online, policy)", self.home)
        self.assertIn("refreshRecommendations(library", self.home)
        self.assertNotIn("search.refresh()", self.home)


if __name__ == "__main__":
    unittest.main()
