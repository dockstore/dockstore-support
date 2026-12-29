package io.dockstore.topicgenerator.client.cli;

import static io.dockstore.topicgenerator.client.cli.TopicGeneratorClient.extractSummaryFromTopic;
import static io.dockstore.topicgenerator.client.cli.TopicGeneratorClient.isSuspiciousTopic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TopicGeneratorTest {

    @Test
    void testSuspiciousTopic() {
        assertTrue(isSuspiciousTopic("The workflow starts by inputting Illumina-sequenced ARTIC data and involves a voyeur."));
        assertFalse(isSuspiciousTopic("The workflow starts by inputting Illumina-sequenced ARTIC data."));

        // Should not be suspicious because it includes a word that is common in biology
        assertFalse(isSuspiciousTopic("Performs a workflow that includes subsetting VCFs, merging and splitting VCFs, and calculating relatedness and sex using VCFTools and PLINK."));
    }

    @Test
    void testExtractSummaryFromTopic() {
        final String summary = "Aligns reads and calls variants.";
        assertEquals(summary, extractSummaryFromTopic("<summary>" + summary + "</summary>"));
        assertEquals(summary, extractSummaryFromTopic("<SUMMARY>\n" + summary + "\n</SUMMARY>"));

        // Text outside the tags is discarded
        assertEquals(summary, extractSummaryFromTopic("Here is the summary:\n<summary>" + summary + "</summary>\nThat is 32 characters."));

        // Only the first pair of tags is used
        assertEquals(summary, extractSummaryFromTopic("<summary>" + summary + "</summary><summary>Another.</summary>"));

        // Missing tags
        assertEquals(summary, extractSummaryFromTopic(summary));
        assertEquals(summary, extractSummaryFromTopic("<summary>" + summary));
        assertEquals(summary, extractSummaryFromTopic(summary + "</summary>"));
    }
}
