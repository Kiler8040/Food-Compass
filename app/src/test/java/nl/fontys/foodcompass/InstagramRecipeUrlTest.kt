package nl.fontys.foodcompass

import nl.fontys.foodcompass.data.source.instagramRecipeUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstagramRecipeUrlTest {
    @Test fun shareText() {
        assertEquals("https://www.instagram.com/reel/ABC_123/",
            instagramRecipeUrl("Watch this https://www.instagram.com/reel/ABC_123/?igsh=abc"))
    }
    @Test fun shareTextWithCaptionAndTracking() {
        assertEquals("https://www.instagram.com/reel/Ab-c_12/",
            instagramRecipeUrl("Recipe of the day!\nhttps://www.instagram.com/reel/Ab-c_12/?igsh=abc\nTry it"))
        assertEquals("https://www.instagram.com/p/ABC/",
            instagramRecipeUrl("https://instagram.com/p/ABC/?utm_source=ig_web_copy_link"))
    }
    @Test fun rejectsOtherHostsAndPaths() {
        assertNull(instagramRecipeUrl("https://instagram.com.evil.example/reel/ABC/"))
        assertNull(instagramRecipeUrl("https://instagram.com/profile/"))
        assertNull(instagramRecipeUrl("300 g meat"))
    }
}
