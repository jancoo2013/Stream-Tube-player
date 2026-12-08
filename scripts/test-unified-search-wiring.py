"""Check the unified Compose entry points without building the Android app."""

import unittest
from pathlib import Path


SOURCE = Path(__file__).resolve().parents[1] / "android/app/src/main/java/com/jancoo2013/extractorlab"


class UnifiedSearchWiring(unittest.TestCase):
    def setUp(self):
        self.activity = (SOURCE / "YoutubeActivity.kt").read_text()
        self.home = (SOURCE / "RecommendationScreens.kt").read_text()
        self.nav = (SOURCE / "LibraryScreens.kt").read_text()
        self.unified = self.activity.split("private fun UnifiedHomePage(", 1)[1].split(
            "private fun SearchResults(", 1
        )[0]
        self.results = self.activity.split("private fun SearchResults(", 1)[1].split(
            "private fun WatchScreen(", 1
        )[0]

    def test_home_and_results_share_one_field(self):
        self.assertIn("if (destination == Destination.HOME) UnifiedHomePage(", self.activity)
        self.assertEqual(self.activity.count("OutlinedTextField("), 1)
        self.assertIn("value = search.draft", self.unified)
        self.assertNotIn("initialGap", self.unified)
        self.assertLess(self.unified.index("BrandMark()"), self.unified.index("OutlinedTextField("))
        self.assertLess(self.unified.index("OutlinedTextField("), self.unified.index("if (showingResults) SearchResults("))

    def test_bottom_navigation_retains_the_three_requested_items(self):
        self.assertNotIn("Destination.SEARCH", self.activity + self.nav)
        self.assertEqual(self.nav.count("NavigationBarItem("), 3)
        for label in ("Главная", "Библиотека", "Настройки"):
            self.assertIn(f'Text("{label}")', self.nav)
        self.assertIn("navigate(Destination.SETTINGS)", self.nav)
        self.assertIn("Destination.libraryEntries.forEach", self.nav)

    def test_channel_card_precedes_videos_and_pagination(self):
        self.assertLess(self.results.index("SearchChannelCard("), self.results.index("items(visibleHits"))
        self.assertIn("pageFooter(searchPages)", self.results)
        self.assertIn("::inspect", self.unified)

    def test_refresh_stays_with_the_visible_content(self):
        self.assertIn("search.refresh()", self.results)
        self.assertNotIn("refreshRecommendations(", self.results)
        self.assertIn("RefreshButton(", self.home)
        self.assertIn("refreshRecommendations(library", self.home)
        self.assertNotIn("search.refresh()", self.home)


if __name__ == "__main__":
    unittest.main()
