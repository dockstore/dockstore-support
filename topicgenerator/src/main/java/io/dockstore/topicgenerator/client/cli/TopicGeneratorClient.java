package io.dockstore.topicgenerator.client.cli;

import static io.dockstore.utils.ConfigFileUtils.getConfiguration;
import static io.dockstore.utils.DockstoreApiClientUtils.setupApiClient;
import static io.dockstore.utils.ExceptionHandler.API_ERROR;
import static io.dockstore.utils.ExceptionHandler.CLIENT_ERROR;
import static io.dockstore.utils.ExceptionHandler.GENERIC_ERROR;
import static io.dockstore.utils.ExceptionHandler.IO_ERROR;
import static io.dockstore.utils.ExceptionHandler.errorMessage;
import static io.dockstore.utils.ExceptionHandler.exceptionMessage;

import com.beust.jcommander.JCommander;
import com.beust.jcommander.MissingCommandException;
import com.beust.jcommander.ParameterException;
import com.google.common.collect.Lists;
import io.dockstore.common.NextflowUtilities;
import io.dockstore.common.NextflowUtilities.NextflowParsingException;
import io.dockstore.openapi.client.ApiClient;
import io.dockstore.openapi.client.ApiException;
import io.dockstore.openapi.client.api.ExtendedGa4GhApi;
import io.dockstore.openapi.client.api.Ga4Ghv20Api;
import io.dockstore.openapi.client.model.FileWrapper;
import io.dockstore.openapi.client.model.Tool;
import io.dockstore.openapi.client.model.ToolVersion;
import io.dockstore.openapi.client.model.ToolVersion.DescriptorTypeEnum;
import io.dockstore.openapi.client.model.UpdateAITopicRequest;
import io.dockstore.topicgenerator.client.cli.TopicGeneratorCommandLineArgs.GenerateTopicsCommand;
import io.dockstore.topicgenerator.client.cli.TopicGeneratorCommandLineArgs.GenerateTopicsCommand.ErrorsCsvHeaders;
import io.dockstore.topicgenerator.client.cli.TopicGeneratorCommandLineArgs.GenerateTopicsCommand.InputCsvHeaders;
import io.dockstore.topicgenerator.client.cli.TopicGeneratorCommandLineArgs.GenerateTopicsCommand.OutputCsvHeaders;
import io.dockstore.topicgenerator.client.cli.TopicGeneratorCommandLineArgs.UploadTopicsCommand;
import io.dockstore.topicgenerator.helper.CSVHelper;
import io.dockstore.utils.ai.AIModel;
import io.dockstore.utils.ai.AIModelFactory;
import io.dockstore.utils.ai.AIModelType;
import io.dockstore.utils.ai.ChuckNorrisFilter;
import io.dockstore.utils.ai.StringFilter;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Scanner;
import org.apache.commons.configuration2.INIConfiguration;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TopicGeneratorClient {
    private static final Logger LOG = LoggerFactory.getLogger(TopicGeneratorClient.class);
    private static final List<StringFilter> STRING_FILTERS = Lists.newArrayList(new ChuckNorrisFilter("en"), new ChuckNorrisFilter("fr-CA-u-sd-caqc"));

    TopicGeneratorClient() {
    }

    public static void main(String[] args) {
        final Instant startTime = Instant.now();
        final TopicGeneratorCommandLineArgs commandLineArgs = new TopicGeneratorCommandLineArgs();
        final JCommander jCommander = new JCommander(commandLineArgs);
        final GenerateTopicsCommand generateTopicsCommand = new GenerateTopicsCommand();
        final UploadTopicsCommand uploadTopicsCommand = new UploadTopicsCommand();
        jCommander.addCommand(generateTopicsCommand);
        jCommander.addCommand(uploadTopicsCommand);

        try {
            jCommander.parse(args);
        } catch (MissingCommandException e) {
            jCommander.usage();
            if (e.getUnknownCommand().isEmpty()) {
                LOG.error("No command entered");
            } else {
                LOG.error("Unknown command");
            }
            exceptionMessage(e, "The command is missing", GENERIC_ERROR);
        } catch (ParameterException e) {
            jCommander.usage();
            exceptionMessage(e, "Error parsing arguments", GENERIC_ERROR);
        }

        if (jCommander.getParsedCommand() == null || commandLineArgs.isHelp()) {
            jCommander.usage();
        } else {
            final INIConfiguration config = getConfiguration(commandLineArgs.getConfig());
            final TopicGeneratorConfig topicGeneratorConfig = new TopicGeneratorConfig(config);
            final TopicGeneratorClient topicGeneratorClient = new TopicGeneratorClient();

            switch (jCommander.getParsedCommand()) {
            case "generate-topics" -> topicGeneratorClient.generateTopics(topicGeneratorConfig, generateTopicsCommand);
            case "upload-topics" -> topicGeneratorClient.uploadTopics(topicGeneratorConfig, uploadTopicsCommand);
            default -> errorMessage("Unknown command", GENERIC_ERROR);
            }
        }

        if (jCommander.getParsedCommand() != null) {
            final Instant endTime = Instant.now();
            LOG.info("{} took {}", jCommander.getParsedCommand(), Duration.between(startTime, endTime));
        }
    }

    /**
     * Generates a topic for public entries by asking the AI model to summarize the content of the entry's primary descriptor.
     * @param topicGeneratorConfig
     */
    private void generateTopics(TopicGeneratorConfig topicGeneratorConfig, GenerateTopicsCommand generateTopicsCommand) {
        final String dockstoreServerUrl = topicGeneratorConfig.dockstoreServerUrl();
        final ApiClient apiClient = setupApiClient(dockstoreServerUrl, topicGeneratorConfig.dockstoreToken());
        final Ga4Ghv20Api ga4Ghv20Api = new Ga4Ghv20Api(apiClient);
        final ExtendedGa4GhApi extendedGa4GhApi = new ExtendedGa4GhApi(apiClient);
        final AIModelType aiModelType = generateTopicsCommand.getAiModel();
        final String inputFileName = generateTopicsCommand.getEntriesCsvFilePath();

        List<TrsIdAndVersionId> aiTopicCandidates;
        if (inputFileName != null) {
            aiTopicCandidates = getAiTopicCandidatesFromFile(generateTopicsCommand.getEntriesCsvFilePath());
        } else {
            aiTopicCandidates = getAiTopicCandidatesFromDockstore(extendedGa4GhApi, generateTopicsCommand.getMax());
        }

        if (aiTopicCandidates.isEmpty()) {
            LOG.info("No AI topic candidates to process");
            return;
        }

        if (generateTopicsCommand.isDryRun()) {
            if (inputFileName == null) {
                writeAITopicCandidates(aiTopicCandidates);
            } else {
                LOG.info("View the AI topic candidates in input file {}", inputFileName);
            }
            return;
        }

        AIModel aiModel = AIModelFactory.createModel(aiModelType);
        LOG.info("Generating topics for AI topic candidates using AI model {}", aiModelType.getModelId());
        final String outputFileNameSuffix = "_" + aiModelType + "_" + Instant.now().truncatedTo(ChronoUnit.SECONDS).toString().replace("-", "").replace(":", "") + ".csv";
        final String unfilteredTopicsFileName = "generated-topics" + outputFileNameSuffix;
        final String filteredTopicsFileName = "filtered-topics" + outputFileNameSuffix;
        final String errorsFileName = "errors" + outputFileNameSuffix;
        int numberOfTopicsGenerated = 0;
        int numberOfCensoredTopics = 0;
        int numberOfFailures = 0;
        try (CSVPrinter unfilteredTopicsCsvPrinter = CSVHelper.createCsvPrinter(unfilteredTopicsFileName, OutputCsvHeaders.class);
                CSVPrinter filteredTopicsCsvPrinter = CSVHelper.createCsvPrinter(filteredTopicsFileName, OutputCsvHeaders.class);
                CSVPrinter errorsCsvPrinter = CSVHelper.createCsvPrinter(errorsFileName, ErrorsCsvHeaders.class)) {
            for (TrsIdAndVersionId aiTopicCandidate: aiTopicCandidates) {
                final String trsId = aiTopicCandidate.trsId();
                final String versionId = aiTopicCandidate.versionId();
                if (StringUtils.isEmpty(versionId)) {
                    LOG.error("Unable to generate topic for entry with TRS ID '{}' and version '{}' because version name is empty, skipping", trsId, versionId);
                    errorsCsvPrinter.printRecord(trsId, versionId, "Version name is empty");
                    numberOfFailures += 1;
                    continue;
                }

                // Get required information to create a prompt
                final String entryType;
                final FileWrapper descriptorFile;
                try {
                    final Tool tool = ga4Ghv20Api.toolsIdGet(trsId, true);
                    entryType = tool.getToolclass().getName().toLowerCase();
                    final List<ToolVersion> filteredVersion = tool.getVersions().stream()
                            .filter(v -> v.getName().equals(aiTopicCandidate.versionId())).toList();
                    if (filteredVersion.isEmpty()) {
                        LOG.error(
                                "Unable to generate topic for entry with TRS ID '{}' and version '{}' because could not retrieve version, skipping",
                                trsId, versionId);
                        errorsCsvPrinter.printRecord(trsId, versionId, "Could not retrieve version");
                        numberOfFailures += 1;
                        continue;
                    }

                    final ToolVersion version = filteredVersion.get(0);
                    descriptorFile = getDescriptorFile(ga4Ghv20Api, trsId, versionId, version.getDescriptorType());
                } catch (ApiException ex) {
                    LOG.error("Failed to get information for AI topic candidate with TRS ID {} and version {} from Dockstore, skipping", trsId, versionId, ex);
                    errorsCsvPrinter.printRecord(trsId, versionId, ex.getMessage().replace("\n", " "));
                    numberOfFailures += 1;
                    continue;
                }

                // Generate topic using AI model
                try {
                    String prompt = "Summarize the " + entryType
                            + " in one sentence that starts with a present tense verb in the <summary> tags. Use a maximum of 150 characters.  Dockstore will display this summary along with the " + entryType + " in search results, and researchers will skim it to decide if the " + entryType + " meets their needs.  A good summary explains the " + entryType + "'s main purpose, what analysis is done, and the important input and output data, in the terms that a bioinformatics professional would use.\n<content>"
                            + descriptorFile.getContent() + "</content>";
                    final double temperature = 0.5; // The amount of randomness injected into the response. Ranges from 0 to 1. Pick 0.5 as the middle ground between predictability and creativity. Ignored by models that do not support a sampling temperature, such as Claude Haiku 5.5.
                    final int outputTokens = 100; // One token is roughly 4 characters. Using 100 tokens because setting it too low might truncate the response. Models that think are given additional room to do so, on top of this limit.
                    AIModel.Response response = aiModel.submitPrompt(AIModel.Prompt.builder().text(prompt).temperature(temperature).outputTokens(outputTokens).effort(AIModel.Prompt.Effort.MEDIUM).thinking(true).build());
                    String cleanedResponse = extractSummaryFromTopic(response.text());
                    response = new AIModel.Response(cleanedResponse, response.isTruncated(), response.inputTokens(), response.outputTokens(), response.cost(), response.stopReason());
                    boolean isCensoredTopic = isSuspiciousTopic(response.text());
                    if (isCensoredTopic) {
                        // Write censored topics to a different file
                        CSVHelper.writeRecord(filteredTopicsCsvPrinter, trsId, versionId, descriptorFile, response);
                        numberOfCensoredTopics += 1;
                    } else {
                        CSVHelper.writeRecord(unfilteredTopicsCsvPrinter, trsId, versionId, descriptorFile, response);
                    }
                    LOG.info("Generated topic for entry with TRS ID {} and version {}.{}", trsId, versionId, isCensoredTopic ? "The topic was filtered because it is potentially offensive" : "");
                    numberOfTopicsGenerated += 1;
                } catch (Exception ex) {
                    LOG.error("Unable to generate topic for entry with TRS ID {} and version {}, skipping", trsId, versionId, ex);
                    errorsCsvPrinter.printRecord(trsId, versionId, ex.getMessage());
                    numberOfFailures += 1;
                }
            }

            LOG.info("Generated {} AI topics. There are {} topics with filtered words. Failed to generate topics for {} entries", numberOfTopicsGenerated, numberOfCensoredTopics, numberOfFailures);
            logFile(numberOfTopicsGenerated, unfilteredTopicsFileName, "View unfiltered generated AI topics in file " + unfilteredTopicsFileName);
            final String filteredTopicAlertMessage = "Manual review of filtered AI topics is required"; // There is a CloudWatch alert that looks for this message in the topic updater log group. Be careful changing this message
            logFile(numberOfCensoredTopics, filteredTopicsFileName, "View filtered generated AI topics in file " + filteredTopicsFileName + ". " + filteredTopicAlertMessage);
            logFile(numberOfFailures, errorsFileName, "View entries that failed AI topic generation in file " + errorsFileName);
        } catch (IOException e) {
            exceptionMessage(e, "Unable to create new CSV output file", IO_ERROR);
        }
    }

    private List<TrsIdAndVersionId> getAiTopicCandidatesFromFile(String inputFileName) {
        List<TrsIdAndVersionId> aiTopicCandidates = new ArrayList<>();
        final Iterable<CSVRecord> entriesCsvRecords = CSVHelper.readFile(inputFileName, InputCsvHeaders.class);
        for (CSVRecord entry: entriesCsvRecords) {
            final String trsId = entry.get(InputCsvHeaders.trsId);
            final String versionId = entry.get(InputCsvHeaders.version);
            aiTopicCandidates.add(new TrsIdAndVersionId(trsId, versionId));
        }
        LOG.info("Retrieved {} AI topic candidates from input file {}", aiTopicCandidates.size(), inputFileName);
        return aiTopicCandidates;
    }

    private List<TrsIdAndVersionId> getAiTopicCandidatesFromDockstore(ExtendedGa4GhApi extendedGa4GhApi, Integer maxCandidates) {
        final String dockstoreServerUrl = extendedGa4GhApi.getApiClient().getBasePath();
        List<TrsIdAndVersionId> aiTopicCandidates = new ArrayList<>();
        final int maxPaginationLimit = 1000;
        if (maxCandidates == null) {
            LOG.info("No maximum specified. Retrieving all AI topic candidates from Dockstore {}", dockstoreServerUrl);
        } else if (maxCandidates > 0) {
            LOG.info("Retrieving a maximum of {} AI topic candidates from Dockstore {}", maxCandidates, dockstoreServerUrl);
        } else {
            errorMessage("--max must be greater than 0", CLIENT_ERROR);
        }

        final int paginationLimit = Math.min(ObjectUtils.firstNonNull(maxCandidates, maxPaginationLimit), maxPaginationLimit);
        int pageNumber = 1;
        Integer totalAiTopicCandidatesCount = null;
        while (maxCandidates == null || aiTopicCandidates.size() < maxCandidates) {
            final int offset = (pageNumber - 1) * paginationLimit;
            try {
                final List<TrsIdAndVersionId> aiTopicCandidatesFromDockstore = extendedGa4GhApi.getAITopicCandidates(offset, paginationLimit).stream()
                        .map(entryLiteAndVersionName -> new TrsIdAndVersionId(entryLiteAndVersionName.getEntryLite().getTrsId(), entryLiteAndVersionName.getVersionName()))
                        .toList();
                aiTopicCandidates.addAll(aiTopicCandidatesFromDockstore);
            } catch (ApiException exception) {
                exceptionMessage(exception, "Could not get AI topic candidates from Dockstore", API_ERROR);
            }

            if (totalAiTopicCandidatesCount == null) {
                try {
                    Map<String, List<String>> responseHeaders = extendedGa4GhApi.getApiClient().getResponseHeaders();
                    List<String> strings = ObjectUtils.firstNonNull(responseHeaders.get("X-total-count"), responseHeaders.get("x-total-count"));
                    totalAiTopicCandidatesCount = Integer.parseInt(strings.get(0));
                } catch (Exception exception) {
                    exceptionMessage(exception, "Could not get X-total-count header value for AI topic candidates", API_ERROR);
                }
            }

            if (maxCandidates == null || maxCandidates > totalAiTopicCandidatesCount) {
                maxCandidates = totalAiTopicCandidatesCount;
            }
            pageNumber += 1;
        }

        LOG.info("Retrieved {} out of {} AI topic candidates from {}", aiTopicCandidates.size(), totalAiTopicCandidatesCount, dockstoreServerUrl);
        return aiTopicCandidates;
    }

    private void writeAITopicCandidates(List<TrsIdAndVersionId> aiTopicCandidates) {
        final String outputFileName = "ai-topic-candidates_" + Instant.now().truncatedTo(ChronoUnit.SECONDS).toString().replace("-", "").replace(":", "") + ".csv";
        try (CSVPrinter csvPrinter = new CSVPrinter(new FileWriter(outputFileName, StandardCharsets.UTF_8), CSVFormat.DEFAULT.builder().setHeader(InputCsvHeaders.class).build())) {
            for (TrsIdAndVersionId aiTopicCandidate: aiTopicCandidates) {
                CSVHelper.writeRecord(csvPrinter, aiTopicCandidate.trsId(), aiTopicCandidate.versionId());
            }
        } catch (IOException e) {
            exceptionMessage(e, "Unable to create new CSV output file", IO_ERROR);
        }
        LOG.info("View the AI topic candidates in file {}", outputFileName);
    }

    private FileWrapper getDescriptorFile(Ga4Ghv20Api ga4Ghv20Api, String trsId, String versionId, List<DescriptorTypeEnum> descriptorTypes) throws ApiException {
        // Get descriptor file content
        FileWrapper descriptorFile = null;
        for (int i = 0; i < descriptorTypes.size(); ++i) {
            DescriptorTypeEnum descriptorType = descriptorTypes.get(i);
            try {
                descriptorFile = ga4Ghv20Api.toolsIdVersionsVersionIdTypeDescriptorGet(trsId, descriptorType.toString(), versionId);
            } catch (ApiException ex) {
                // Rethrow exception if this is the last descriptor type and no descriptor file was found. Otherwise, try the next descriptor type
                if (i == descriptorTypes.size() - 1) {
                    throw ex;
                }
                continue;
            }

            if (descriptorType == DescriptorTypeEnum.NFL) {
                // For nextflow workflows, find the main script. Otherwise, use the nextflow.config file (which is a nextflow workflow's primary descriptor in Dockstore terms)
                Optional<FileWrapper> nextflowMainScript = getNextflowMainScript(descriptorFile.getContent(), ga4Ghv20Api, trsId, versionId, descriptorType);
                if (nextflowMainScript.isPresent()) {
                    descriptorFile = nextflowMainScript.get();
                }
            }
        }

        return descriptorFile;
    }

    private Optional<FileWrapper> getNextflowMainScript(String nextflowConfigFileContent, Ga4Ghv20Api ga4Ghv20Api, String trsId, String versionId, DescriptorTypeEnum descriptorType) {
        final String mainScriptPath;
        try {
            mainScriptPath = NextflowUtilities.grabConfig(nextflowConfigFileContent).getString("manifest.mainScript", "main.nf");
        } catch (NextflowParsingException e) {
            LOG.error("Could not grab config", e);
            return Optional.empty();
        }
        try {
            return Optional.of(ga4Ghv20Api.toolsIdVersionsVersionIdTypeDescriptorRelativePathGet(trsId, descriptorType.toString(), versionId, mainScriptPath));
        } catch (ApiException exception) {
            LOG.error("Could not get Nextflow main script {}", mainScriptPath, exception);
            return Optional.empty();
        }
    }

    /**
     * Logs the file name if the number of results is greater than 0. Otherwise deletes the file
     * @param numberOfResults
     * @param resultsFileName
     * @param logMessage
     */
    private void logFile(int numberOfResults, String resultsFileName, String logMessage) {
        if (numberOfResults == 0) {
            FileUtils.deleteQuietly(FileUtils.getFile(resultsFileName));
        } else {
            LOG.info("{}", logMessage);
        }
    }

    private void uploadTopics(TopicGeneratorConfig topicGeneratorConfig, UploadTopicsCommand uploadTopicsCommand) {
        final ApiClient apiClient = setupApiClient(topicGeneratorConfig.dockstoreServerUrl(), topicGeneratorConfig.dockstoreToken());
        final ExtendedGa4GhApi extendedGa4GhApi = new ExtendedGa4GhApi(apiClient);
        final Iterable<CSVRecord> entriesWithAITopics;

        LOG.info("Reading file {}", uploadTopicsCommand.getAiTopicsCsvFilePath());
        if (uploadTopicsCommand.getAiTopicsCsvFilePath().startsWith("s3://")) {
            entriesWithAITopics = CSVHelper.readS3File(uploadTopicsCommand.getAiTopicsCsvFilePath(), OutputCsvHeaders.class);
        } else {
            entriesWithAITopics = CSVHelper.readFile(uploadTopicsCommand.getAiTopicsCsvFilePath(), OutputCsvHeaders.class);
        }
        int numberOfTopicsUploaded = 0;
        int numberOfTopicsSkippedUpload = 0;
        final Scanner scanner = new Scanner(System.in);

        for (CSVRecord entryWithAITopic: entriesWithAITopics) {
            // This command's input CSV headers are the generate-topic command's output headers
            final String trsId = entryWithAITopic.get(OutputCsvHeaders.trsId);
            final String aiTopic = entryWithAITopic.get(OutputCsvHeaders.aiTopic);
            final String version = entryWithAITopic.get(OutputCsvHeaders.version);

            if (uploadTopicsCommand.isReview()) {
                System.out.printf("%nReview the following topic for TRS ID %s and version %s:%n", trsId, version);
                System.out.printf("%s%n%n", aiTopic);
                String approved = null;

                while (!"y".equals(approved) && !"n".equals(approved)) {
                    if (approved != null) {
                        System.out.print("Invalid response. ");
                    }
                    System.out.print("Do you approve the topic for upload to Dockstore? y/n [enter]: ");
                    approved = scanner.nextLine().trim();
                }

                if ("n".equals(approved)) {
                    LOG.info("Skipping topic upload for {}", trsId);
                    numberOfTopicsSkippedUpload += 1;
                    continue;
                }
            }

            try {
                extendedGa4GhApi.updateAITopic(new UpdateAITopicRequest().aiTopic(aiTopic), version, trsId);
                numberOfTopicsUploaded += 1;
                LOG.info("Uploaded AI topic for {}", trsId);
            } catch (ApiException exception) {
                numberOfTopicsSkippedUpload += 1;
                LOG.error("Could not upload AI topic for {}", trsId, exception);
            }

        }
        LOG.info("Uploaded {} AI topics. Skipped upload for {} AI topics", numberOfTopicsUploaded, numberOfTopicsSkippedUpload);
    }

    static boolean isSuspiciousTopic(String aiTopic) {
        for (StringFilter filter : STRING_FILTERS) {
            if (filter.isSuspiciousTopic(aiTopic)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Extracts the text between the first pair of summary tags, discarding anything the model wrote before or after them.
     * If the opening tag is missing, the text starts at the beginning of the response, and if the closing tag is missing, it runs to the end.
     */
    public static String extractSummaryFromTopic(String aiTopic) {
        final String openingTag = "<summary>";
        final int openingTagIndex = Strings.CI.indexOf(aiTopic, openingTag);
        final String afterOpeningTag = openingTagIndex >= 0 ? aiTopic.substring(openingTagIndex + openingTag.length()) : aiTopic;
        final int closingTagIndex = Strings.CI.indexOf(afterOpeningTag, "</summary>");
        return (closingTagIndex >= 0 ? afterOpeningTag.substring(0, closingTagIndex) : afterOpeningTag).trim();
    }

    public record TrsIdAndVersionId(String trsId, String versionId) {
    }
}
