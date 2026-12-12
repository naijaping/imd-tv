package org.imdtv.iptvtv.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SupportRowTest {
    @Test fun siteLabelIsTheSiteUrlWithoutSchemeOrSlash() {
        assertEquals("github.com/naijaping/imd-tv", SITE_LABEL)
        assertEquals("https://$SITE_LABEL/", SITE_URL)
    }
}
