package org.entcore.common.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class HtmlUtilsTest {

    @Test
    public void unescapeHtmlEntitiesShouldDecodeApostrophes() {
        assertEquals("L'école > l'été", HtmlUtils.unescapeHtmlEntities("L&apos;école &gt; l&#39;été"));
    }

    @Test
    public void stripTagsKeepLineBreaksShouldReplaceBlocksAndBrByNewLines() {
        assertEquals("Bonjour, Paul\n2e ligne\n3e ligne",
                HtmlUtils.stripTagsKeepLineBreaks("<p>Bonjour, <strong>Paul</strong></p><p>2e ligne<br>3e ligne</p>"));
        assertEquals("a\nb", HtmlUtils.stripTagsKeepLineBreaks("a<br class=\"x\"/>b"));
    }

    @Test
    public void stripTagsKeepLineBreaksShouldNotKeepBlankLines() {
        assertEquals("a\nb", HtmlUtils.stripTagsKeepLineBreaks("<ul><li><p>a</p></li></ul><p><br></p><p>b</p>"));
        assertEquals("", HtmlUtils.stripTagsKeepLineBreaks("<p></p>"));
        assertEquals("", HtmlUtils.stripTagsKeepLineBreaks(null));
    }
}
