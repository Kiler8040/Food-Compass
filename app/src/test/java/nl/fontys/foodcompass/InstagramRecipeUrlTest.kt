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
    @Test fun rejectsOtherHostsAndPaths() {
        assertNull(instagramRecipeUrl("https://instagram.com.evil.example/reel/ABC/"))
        assertNull(instagramRecipeUrl("https://instagram.com/profile/"))
        assertNull(instagramRecipeUrl("300 g meat"))
    }
}
