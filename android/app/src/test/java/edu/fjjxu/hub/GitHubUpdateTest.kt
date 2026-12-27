package edu.fjjxu.hub

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdateTest {
    @Test fun ordersSpecialVersionBetween072And073(){
        assertTrue(GitHubUpdate.isNewer("0.7.21","0.7.2"))
        assertTrue(GitHubUpdate.isNewer("0.7.3","0.7.21"))
        assertFalse(GitHubUpdate.isNewer("0.7.2","0.7.21"))
        assertFalse(GitHubUpdate.isNewer("0.7.21","0.7.3"))
    }
}
