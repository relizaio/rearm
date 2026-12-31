<template>
    <div class="release-view">
        <div v-if="isLoading" class="release-loading-overlay">
            <n-spin size="large" />
        </div>
        <div v-show="!isLoading">
            <div class="row">

            <n-modal
                v-model:show="showExportSBOMModal"
                title='Export Release BOM'
                preset="dialog"
                :style="releaseSbomScoreShown ? 'width: 90%; max-width: 1100px' : undefined"
                :show-icon="false" >
                <n-form-item label="Select BOM Type">
                    <n-radio-group v-model:value="exportBomType" name="xBomType">
                        <n-radio-button value="SBOM">
                            <span style="display: inline-flex; align-items: center;">
                                SBOM
                                <n-tooltip trigger="hover">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Software Bill of Materials - a list of dependencies in your software.
                                </n-tooltip>
                            </span>
                        </n-radio-button>
                        <n-radio-button value="OBOM">
                            <span style="display: inline-flex; align-items: center;">
                                OBOM
                                <n-tooltip trigger="hover">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Operations Bill of Materials - presents this release as a set of runtime and deployment dependencies based on its deliverables.
                                </n-tooltip>
                            </span>
                        </n-radio-button>
                        <n-radio-button value="VDR">
                            <span style="display: inline-flex; align-items: center;">
                                VDR
                                <n-tooltip trigger="hover">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Vulnerability Disclosure Report - a report of known vulnerabilities affecting this release.
                                </n-tooltip>
                            </span>
                        </n-radio-button>
                        <n-radio-button value="VEX">
                            <span style="display: inline-flex; align-items: center;">
                                VEX
                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Vulnerability Exploitability eXchange - a machine-readable statement of which vulnerabilities do or do not affect this release. Includes the same component list as the VDR, filtered to decided analysis statements. Suppressed statements (NOT_AFFECTED / FALSE_POSITIVE / RESOLVED) are always included so consumers see non-actionable decisions; IN_TRIAGE is excluded by default per CISA guidance.
                                </n-tooltip>
                            </span>
                        </n-radio-button>
                        <n-radio-button value="CLE">
                            <span style="display: inline-flex; align-items: center;">
                                CLE
                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Common Lifecycle Enumeration document for this release - the merged history of release / end-of-marketing / end-of-distribution / end-of-support / end-of-life events that apply to this release.
                                </n-tooltip>
                            </span>
                        </n-radio-button>
                        <!-- A BOM TYPE, not a format of the SBOM. These are different
                             DOCUMENTS assembled in the browser from the support attestations
                             and the org prose: no component graph, no dependency structure,
                             and none of the BOM-shaping options apply to them. They used to
                             sit among the SBOM formats, which meant every control below had
                             to carry a v-if naming them -- five separate places that had to
                             stay in step, and the reason "Top Level Dependencies Only" was
                             once silently dropped on the floor for an addendum export.
                             Splitting the type makes that structural. -->
                        <n-radio-button v-if="supportExportFormats.length" value="SUPPORT">
                            <span style="display: inline-flex; align-items: center;">
                                Support
                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    The support documents for this release: the addendum listing every component with its level of support and end-of-support date, and the plain-language device support statement. These are separate documents, not encodings of the BOM.
                                </n-tooltip>
                            </span>
                        </n-radio-button>
                    </n-radio-group>
                </n-form-item>
                <n-form v-if="exportBomType === 'SBOM'">
                    <!-- Everything below shapes the BOM, and every control here reaches the
                         export that reads it. It used to carry a v-if naming the support
                         documents, because those shared this form; they have their own now,
                         so the "enabled and silently ignored" failure this guarded against
                         cannot be reintroduced by forgetting a condition. -->
                    <n-form-item>
                        <template #label>
                            <span style="display: inline-flex; align-items: center;">
                                Select SBOM configuration for export
                                <n-tooltip trigger="hover">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Choose which SBOM configuration to use for the export: <br />
                                    - DELIVERABLE will only include SBOMs belonging to deliverables <br />
                                    - RELEASE will only include SBOMs belonging to the whole release <br />
                                    - SCE will only include SBOMs belonging to Source Code Entries
                                </n-tooltip>
                            </span>
                        </template>
                        <n-radio-group v-model:value="selectedRebomType" name="rebomTypesRG">
                            <n-radio-button
                                v-for="abtn in rebomTypes"
                                :key="abtn.value"
                                :value="abtn.value"
                                :label="abtn.key"
                            />
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item label="Format">
                        <n-radio-group v-model:value="selectedSbomMediaType" name="sbomMediaType">
                            <n-radio-button value="JSON">CycloneDX 1.6 (JSON)</n-radio-button>
                            <n-radio-button value="CSV">CSV</n-radio-button>
                            <n-radio-button value="EXCEL">EXCEL</n-radio-button>
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item v-if="selectedSbomMediaType === 'JSON'">
                        <template #label>
                            <span style="display: inline-flex; align-items: center;">
                                Select structure
                                <n-tooltip trigger="hover">
                                    <template #trigger>
                                        <n-icon size="16" style="margin-left: 4px;">
                                            <QuestionCircle20Regular />
                                        </n-icon>
                                    </template>
                                    Choose the structure of the exported CycloneDX SBOM: <br />
                                    - Hierarchical option would nest components within components. <br />
                                    - Flat option still preserves "dependencies" entries if present.
                                </n-tooltip>
                            </span>
                        </template>
                        <n-radio-group v-model:value="selectedBomStructureType" name="bomStructureType">
                            <n-radio-button
                                v-for="abtn in bomStructureTypes"
                                :key="abtn.value"
                                :value="abtn.value"
                                :label="abtn.key"
                            />
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item>
                        <span style="display: inline-flex; align-items: center;">
                            Top Level Dependencies Only:
                            <n-tooltip trigger="hover">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                Only include direct dependencies of the software, excluding transitive dependencies.
                            </n-tooltip>
                        </span>
                        <n-switch style="margin-left: 5px;" v-model:value="tldOnly"/>
                    </n-form-item>
                    <!-- WHAT OF OURS THE EXPORTED FILE CARRIES, as two questions rather than
                         one, because they have different answers and different readers.

                         An FDA premarket submission wants the support attestations and does
                         not care that ReARM assembled the file. A BOM handed to a customer
                         wants to read as the manufacturer's own content, with our tooling
                         markers out of it. Those are opposite settings on the same release,
                         which is why they are per EXPORT and not another organization switch.

                         The flags travel with the request whatever the format. What they
                         cannot do is CHANGE a CSV or EXCEL export: rebom renders those from a
                         fixed column list carrying neither component properties nor document
                         metadata, so there is nothing of ours in them to add or remove. The
                         form says so rather than leaving live-looking switches over a file they
                         do not move.

                         HOW MANY SWITCHES SHOW IS NOT FIXED. Support is offered only when the
                         server offers the option, so this form shows one control or two and
                         nothing below it may say "these two". -->
                    <!-- DISABLED WITH A HINT, not absent, when the organization does not publish
                         support attestations: the reader sees that the option exists and where
                         it is turned on. A disabled switch still sends null (the organization
                         default), so the server refusal of an explicit true stays unreachable
                         from here. Supersedes the 2026-09-22 "absent, not disabled" decision:
                         SCORE-12 round 1 D-2 / round 2 ADR-2, operator input of 2026-10-07.
                         The gate reads the RELEASE organization's supportExportState, never the
                         organization selected in the header: SCORE-21 round 2 ADR-11, after
                         run 1 T-1. Unknown (checking, failed) is disabled too, with its own hint. -->
                    <n-form-item v-if="orgSupportInjectionSupported">
                        <span style="display: inline-flex; align-items: center;">
                            Include support metadata:
                            <n-tooltip trigger="hover" style="max-width: 380px;">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                Adds the support attestations (status, party, dates, justification) to each component as reliza:support:* properties, for FDA premarket submissions.
                            </n-tooltip>
                        </span>
                        <n-switch style="margin-left: 5px;" v-model:value="includeSupportMetadata"
                            :disabled="!orgSupportInjectionEnabled" data-testid="export-include-support-metadata"/>
                    </n-form-item>
                    <div v-if="exportSupportHint" data-testid="export-support-hint"
                        style="color: #999; font-size: 12px; margin-top: -8px; margin-bottom: 10px; max-width: 620px;">
                        {{ exportSupportHint }}
                    </div>
                    <!-- The older-server case, which is NOT the org-disabled one above: a backend
                         that does not declare the setting at all has nothing the operator can go
                         and change, so the switch is absent and this says why. The two hints
                         never show together. -->
                    <div v-if="!orgSupportInjectionSupported"
                        style="color: #999; font-size: 12px; margin-bottom: 10px; max-width: 620px;">
                        This server does not offer the support-metadata disclosure yet, so that
                        option is not shown. The server runs an older version of ReARM, from
                        before this feature.
                        Updating the server adds it.
                    </div>
                    <n-form-item>
                        <span style="display: inline-flex; align-items: center;">
                            Include internal metadata:
                            <n-tooltip trigger="hover" style="max-width: 380px;">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                Keeps ReARM's own markers (reliza:* properties other than support) in the export; off removes them. The signing record (reliza:export:signed) stays: it describes the file. With either setting, what your SBOM generator wrote, build paths included, is exported as uploaded, and metadata.tools names ReARM, with its version, beside the tools that produced the SBOMs.
                            </n-tooltip>
                        </span>
                        <n-switch style="margin-left: 5px;" v-model:value="includeInternalMetadata"/>
                    </n-form-item>
                    <div v-if="metadataFlagsInertForFormat"
                        style="color: #999; font-size: 12px; margin-top: -8px; margin-bottom: 10px; max-width: 620px;">
                        The metadata options above do not change a CSV or EXCEL export: those
                        encodings carry a fixed column list with no component properties and no
                        document metadata, so there is nothing of ReARM's in them either way.
                        Choose CycloneDX 1.6 (JSON) to use them.
                    </div>
                    <div v-if="exportMetadataArgsUnsupported"
                        style="color: #999; font-size: 12px; margin-top: -8px; margin-bottom: 10px; max-width: 620px;">
                        This server does not support the per-export metadata options, so exports
                        use the organization default whatever these are set to.
                    </div>
                    <n-form-item>
                        <span style="display: inline-flex; align-items: center;">
                            Ignore Optional Dependencies:
                            <n-tooltip trigger="hover">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                When on, excludes test and development dependencies from the export. <br /><br />
                                This will exclude dependencies with Optional or External scope. <br />
                                This will also exclude dependencies with any of the following CycloneDX taxonomy properties: <br />
                                - cdx:maven:component_scope (set to 'test')<br />
                                - cdx:npm:package:development (set to 'true')<br />
                                - cdx:nuget:development (set to 'true')<br />
                                - cdx:go:build_tag (set to 'test', 'testing', 'dev', 'development')<br />
                                - cdx:gradle:component_scope (set to 'testImplementation', 'testCompile', 'testRuntime')
                            </n-tooltip>
                        </span>
                        <n-switch style="margin-left: 5px;" v-model:value="ignoreDev"/>
                    </n-form-item>
                    <!-- SCORE-11. Beside the other filters that shape WHICH COMPONENTS the BOM
                         lists, not among the metadata switches: unlike those it changes CSV and
                         EXCEL too (rebom stores the filtered merge and renders all three from it),
                         so the "inert for this format" line above must not read as covering it.
                         Disabled, not hidden, on a server without it: the operator asked for a
                         document this server cannot make, and the reason is worth showing. -->
                    <n-form-item>
                        <span style="display: inline-flex; align-items: center;">
                            Leave out file components:
                            <n-tooltip trigger="hover" style="max-width: 380px;">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                <span v-if="exportFileSwitchAvailable">
                                    Drops components of type file (for example a container image's file inventory, which has no version or supplier) from the exported BOM and from the score. CISA 2026 allows an SBOM to exclude non-code files. The exported file records how many were left out.
                                </span>
                                <span v-else>Not available on this server.</span>
                            </n-tooltip>
                        </span>
                        <n-switch style="margin-left: 5px;" data-testid="export-exclude-file-components"
                            v-model:value="excludeFileComponents" :disabled="!exportFileSwitchAvailable"/>
                    </n-form-item>
                    <!-- FDAW-280 3.7: like the file switch it shapes which components every media type
                         lists, and is disabled, not hidden, on a server without it. -->
                    <n-form-item>
                        <span style="display: inline-flex; align-items: center;">
                            Include components classified Dev:
                            <n-tooltip trigger="hover" style="max-width: 380px;">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                <span v-if="exportDevSwitchAvailable">
                                    Components your organization classified as Dev, on the component or by an SBOM rule, are left out of the export by default, in every format. Turn this on to list them. A JSON export records how many in reliza:export:devClassifiedExcluded or reliza:export:devClassifiedIncluded, an EXCEL export on its About sheet; a CSV export has no place for it. This is not Ignore Optional Dependencies, which reads what the SBOM generator marked.
                                </span>
                                <span v-else>Not available on this server.</span>
                            </n-tooltip>
                        </span>
                        <n-switch style="margin-left: 5px;" data-testid="export-include-dev-classified"
                            v-model:value="includeDevClassified" :disabled="!exportDevSwitchAvailable"/>
                    </n-form-item>
                    <n-form-item>
                        <div style="width: 100%;">
                            <div style="display: inline-flex; align-items: center;">
                                <span style="display: inline-flex; align-items: center;">
                                    Filter by Artifact Coverage Type:
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        When on, excludes entire artifacts tagged with specific coverage types (Dev, Test, Build Time) from the exported BOM.
                                    </n-tooltip>
                                </span>
                                <n-switch style="margin-left: 5px;" v-model:value="filterCoverageType" :disabled="!hasCoverageTypeTaggedArtifacts"/>
                            </div>
                            <div v-if="!hasCoverageTypeTaggedArtifacts" style="color: #999; font-size: 12px; margin-top: 4px;">
                                No artifacts with coverage type tags found on this release.
                            </div>
                            <div v-if="filterCoverageType && hasCoverageTypeTaggedArtifacts" style="margin-top: 8px; padding-left: 16px;">
                                <div style="display: flex; align-items: center; margin-bottom: 4px;">
                                    <span style="width: 90px;">Exclude Dev:</span>
                                    <n-switch v-model:value="excludeDev" size="small"/>
                                </div>
                                <div style="display: flex; align-items: center; margin-bottom: 4px;">
                                    <span style="width: 90px;">Exclude Test:</span>
                                    <n-switch v-model:value="excludeTest" size="small"/>
                                </div>
                                <div style="display: flex; align-items: center;">
                                    <span style="width: 90px;">Exclude Build:</span>
                                    <n-switch v-model:value="excludeBuildTime" size="small"/>
                                </div>
                            </div>
                        </div>
                    </n-form-item>
                    <n-space :size="8" style="margin-top: 5px;">
                        <!-- SCORE-6: scores the document Export gives for the same options. Beside
                             Export, no permission gate of its own: the backend checks the same
                             download permission the export needs. -->
                        <n-spin :show="sbomScorePending" small>
                            <n-tooltip trigger="hover" :disabled="!releaseSbomScoreDisabled">
                                <template #trigger>
                                    <span>
                                        <n-button type="default"
                                            data-testid="release-sbom-score"
                                            :disabled="releaseSbomScoreButtonDisabled"
                                            @click="scoreReleaseSbom">
                                            <span v-if="sbomScorePending" class="ml-2">Checking...</span>
                                            <span v-else>Check this export</span>
                                        </n-button>
                                    </span>
                                </template>
                                The check applies to SBOM exports in JSON
                            </n-tooltip>
                        </n-spin>
                        <n-spin :show="bomExportPending" small>
                            <n-button type="success" 
                                :disabled="bomExportPending"
                                @click="exportReleaseSbom(tldOnly, ignoreDev, selectedBomStructureType, selectedRebomType, selectedSbomMediaType)">
                                <span v-if="bomExportPending" class="ml-2">Exporting...</span>
                                <span v-else>Export</span>
                            </n-button>
                        </n-spin>
                    </n-space>
                    <!-- SCORE-35: whether the file just exported is signed, read from that file. -->
                    <div v-if="exportSigningLine" data-testid="export-signing-status" style="font-size: 12px; margin-top: 6px; max-width: 620px;">{{ exportSigningLine }}</div>
                </n-form>
                <n-form v-if="exportBomType === 'OBOM'">
                    <h3>Format: CycloneDX 1.6 (JSON)</h3>
                    <n-button type="success" 
                        @click.prevent="exportReleaseObom">
                        <span v-if="bomExportPending" class="ml-2">Exporting...</span>
                        <span v-else>Export</span>
                    </n-button>
                </n-form>
                <n-form v-if="exportBomType === 'VDR'">
                    <n-form-item label="Format">
                        <n-radio-group v-model:value="vdrExportFormat" name="vdrFormat">
                            <n-radio-button value="JSON">CycloneDX 1.6 (JSON)</n-radio-button>
                            <n-radio-button value="PDF">PDF</n-radio-button>
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item>
                        Include Suppressed:<n-switch style="margin-left: 5px;" v-model:value="vdrIncludeSuppressed"/>
                    </n-form-item>
                    <n-form-item label="Snapshot Type (optional)">
                        <n-radio-group v-model:value="vdrSnapshotType" name="vdrSnapshotType">
                            <n-radio-button value="NONE">
                                <span style="display: inline-flex; align-items: center;">
                                    Current State
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export the current state of vulnerabilities without any historical filtering.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button value="DATE">
                                <span style="display: inline-flex; align-items: center;">
                                    By Date
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export vulnerabilities as they existed at a specific date and time.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button v-if="updatedRelease?.metrics?.firstScanned || updatedRelease?.metrics?.lastScanned" value="FIRST_SCANNED">
                                <span style="display: inline-flex; align-items: center;">
                                    First Scanned
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        <span v-if="updatedRelease?.metrics?.firstScanned">Export vulnerabilities as they existed when this release was first scanned for vulnerabilities.</span>
                                        <span v-else>Estimated snapshot — exact first scan date not recorded; using release creation date + 6 hours as cutoff.</span>
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button value="LIFECYCLE">
                                <span style="display: inline-flex; align-items: center;">
                                    By Lifecycle
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export vulnerabilities as they existed when the release reached a specific lifecycle stage.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button v-if="myUser && myUser.installationType && myUser.installationType !== 'OSS'" value="APPROVAL">
                                <span style="display: inline-flex; align-items: center;">
                                    By Approval
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export vulnerabilities as they existed when a specific approval was granted.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item v-if="vdrSnapshotType === 'DATE'" label="Cut-off Date">
                        <n-date-picker
                            v-model:value="vdrCutoffDate"
                            type="datetime"
                            placeholder="Select date/time"
                            clearable
                            format="yyyy-MM-dd HH:mm"
                            :is-date-disabled="(ts: number) => updatedRelease && updatedRelease.createdDate ? ts < new Date(updatedRelease.createdDate).setHours(0,0,0,0) : false"
                        />
                    </n-form-item>
                    <n-form-item v-if="vdrSnapshotType === 'LIFECYCLE'" label="Lifecycle Stage">
                        <n-select
                            v-model:value="vdrTargetLifecycle"
                            :options="vdrLifecycleSelectOptions"
                            placeholder="Select lifecycle stage"
                            clearable
                            filterable
                            style="max-width: 400px;"
                        />
                    </n-form-item>
                    <n-form-item v-if="vdrSnapshotType === 'APPROVAL'" label="Approval Entry">
                        <n-select
                            v-model:value="vdrTargetApproval"
                            :options="approvalEventSelectOptions"
                            :placeholder="approvalEventSelectOptions.length === 0 ? 'No approval events available' : 'Select approval entry'"
                            :disabled="approvalEventSelectOptions.length === 0"
                            clearable
                            filterable
                            style="max-width: 400px;"
                        />
                    </n-form-item>
                    <n-form-item v-if="vdrExportFormat === 'PDF'">
                        Include ReARM tool attribution:<n-switch style="margin-left: 5px;" v-model:value="vdrIncludeToolAttribution"/>
                    </n-form-item>
                    <n-spin :show="bomExportPending || vdrPdfExportPending" small style="margin-top: 5px;">
                        <n-button type="success" 
                            :disabled="bomExportPending || vdrPdfExportPending"
                            @click="vdrExportFormat === 'PDF' ? exportReleaseVdrPdf() : exportReleaseVdr()">
                            <span v-if="bomExportPending || vdrPdfExportPending" class="ml-2">Exporting...</span>
                            <span v-else>Export</span>
                        </n-button>
                    </n-spin>
                </n-form>
                <n-form v-if="exportBomType === 'VEX'">
                    <n-form-item label="Format">
                        <n-radio-group v-model:value="vexFormat" name="vexFormat">
                            <n-radio-button value="CDX">CycloneDX 1.6 VEX (JSON)</n-radio-button>
                            <n-radio-button value="OPENVEX">OpenVEX 0.2.0 (JSON)</n-radio-button>
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item>
                        <span style="display: inline-flex; align-items: center;">
                            Include In-Triage:<n-switch style="margin-left: 5px;" v-model:value="vexIncludeInTriage"/>
                            <n-tooltip trigger="hover">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                Include vulnerabilities still under investigation (IN_TRIAGE) and findings without an analysis decision. CISA guidance recommends leaving this off for published VEX documents.
                            </n-tooltip>
                        </span>
                    </n-form-item>
                    <n-form-item label="Snapshot Type (optional)">
                        <n-radio-group v-model:value="vdrSnapshotType" name="vexSnapshotType">
                            <n-radio-button value="NONE">
                                <span style="display: inline-flex; align-items: center;">
                                    Current State
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export the current set of VEX statements without any historical filtering.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button value="DATE">
                                <span style="display: inline-flex; align-items: center;">
                                    By Date
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export VEX statements as they existed at a specific date and time.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button v-if="updatedRelease?.metrics?.firstScanned || updatedRelease?.metrics?.lastScanned" value="FIRST_SCANNED">
                                <span style="display: inline-flex; align-items: center;">
                                    First Scanned
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        <span v-if="updatedRelease?.metrics?.firstScanned">Export VEX statements as they existed when this release was first scanned.</span>
                                        <span v-else>Estimated snapshot — exact first scan date not recorded; using release creation date + 6 hours as cutoff.</span>
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button value="LIFECYCLE">
                                <span style="display: inline-flex; align-items: center;">
                                    By Lifecycle
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export VEX statements as they existed when the release reached a specific lifecycle stage.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                            <n-radio-button v-if="myUser && myUser.installationType && myUser.installationType !== 'OSS'" value="APPROVAL">
                                <span style="display: inline-flex; align-items: center;">
                                    By Approval
                                    <n-tooltip trigger="hover">
                                        <template #trigger>
                                            <n-icon size="16" style="margin-left: 4px;">
                                                <QuestionCircle20Regular />
                                            </n-icon>
                                        </template>
                                        Export VEX statements as they existed when a specific approval was granted.
                                    </n-tooltip>
                                </span>
                            </n-radio-button>
                        </n-radio-group>
                    </n-form-item>
                    <n-form-item v-if="vdrSnapshotType === 'DATE'" label="Cut-off Date">
                        <n-date-picker
                            v-model:value="vdrCutoffDate"
                            type="datetime"
                            placeholder="Select date/time"
                            clearable
                            format="yyyy-MM-dd HH:mm"
                            :is-date-disabled="(ts: number) => updatedRelease && updatedRelease.createdDate ? ts < new Date(updatedRelease.createdDate).setHours(0,0,0,0) : false"
                        />
                    </n-form-item>
                    <n-form-item v-if="vdrSnapshotType === 'LIFECYCLE'" label="Lifecycle Stage">
                        <n-select
                            v-model:value="vdrTargetLifecycle"
                            :options="vdrLifecycleSelectOptions"
                            placeholder="Select lifecycle stage"
                            clearable
                            filterable
                            style="max-width: 400px;"
                        />
                    </n-form-item>
                    <n-form-item v-if="vdrSnapshotType === 'APPROVAL'" label="Approval Entry">
                        <n-select
                            v-model:value="vdrTargetApproval"
                            :options="approvalEventSelectOptions"
                            :placeholder="approvalEventSelectOptions.length === 0 ? 'No approval events available' : 'Select approval entry'"
                            :disabled="approvalEventSelectOptions.length === 0"
                            clearable
                            filterable
                            style="max-width: 400px;"
                        />
                    </n-form-item>
                    <n-spin :show="bomExportPending" small style="margin-top: 5px;">
                        <n-button type="success"
                            :disabled="bomExportPending"
                            @click="exportReleaseVex()">
                            <span v-if="bomExportPending" class="ml-2">Exporting...</span>
                            <span v-else>Export</span>
                        </n-button>
                    </n-spin>
                </n-form>
                <n-form v-if="exportBomType === 'SUPPORT'">
                    <n-form-item label="Format">
                        <n-radio-group v-model:value="selectedSbomMediaType" name="supportDocType">
                            <!-- Built from supportExportFormats so "which documents can this
                                 release produce" is answered once. The device statement is
                                 PRODUCT-only, and a radio for a document that cannot be made
                                 is an invitation to press a button that refuses. -->
                            <n-radio-button v-for="fmt in supportExportFormats" :key="fmt.value"
                                :value="fmt.value">{{ fmt.label }}</n-radio-button>
                        </n-radio-group>
                    </n-form-item>
                    <n-alert v-if="selectedSbomMediaType === 'DEVICE_STATEMENT'" type="default"
                        :show-icon="false" style="font-size: 12px; max-width: 620px; margin-bottom: 10px;">
                        A plain-language statement for patients, caregivers and biomedical
                        engineers: the device's support dates, and the manufacturer's own
                        labeling text. Generated for PRODUCT releases only, and only once all
                        three organization statements have been authored.
                    </n-alert>
                    <n-alert v-if="isAddendumExport" type="default"
                        :show-icon="false" style="font-size: 12px; max-width: 620px; margin-bottom: 10px;">
                        Every component in this release with its level of support, the end-of-support
                        date where one is attested and the justification where none is, plus the
                        device support window. The counts come from
                        the coverage gauge, so this document and the page always agree.
                    </n-alert>
                    <n-spin :show="bomExportPending" small style="margin-top: 5px;">
                        <!-- statementBlockedHere survives the split even though the radio it
                             guards is no longer rendered on a component release. The release
                             is fetched asynchronously behind an already-open modal, so the
                             PRODUCT answer can change under the selection; the guard costs a
                             boolean and the failure it prevents is a refusal dialog after a
                             click that should never have been enabled. -->
                        <n-button type="success"
                            :disabled="bomExportPending || statementBlockedHere"
                            @click="exportSupportDocument">
                            <span v-if="bomExportPending" class="ml-2">Exporting...</span>
                            <span v-else>Export</span>
                        </n-button>
                    </n-spin>
                </n-form>
                <n-form v-if="exportBomType === 'CLE'">
                    <!-- Deliberately NOT labelled "CLE 1.0.0". That is a conformance claim on a
                         file a customer may hand to a regulator, and we do not currently meet it:
                         endOfSupport events carry no resolvable supportId (the spec makes it
                         mandatory), event ids are recomputed per export rather than persisted, and
                         there is no pagination. Restore the version claim only when those are
                         fixed -- see ai-plans/fda-readiness-1-plan.md in rearm-core. -->
                    <h3>Format: Common Lifecycle Enumeration (JSON)</h3>
                    <n-button type="success"
                        :disabled="bomExportPending"
                        @click.prevent="exportReleaseCle">
                        <span v-if="bomExportPending" class="ml-2">Exporting...</span>
                        <span v-else>Export</span>
                    </n-button>
                </n-form>
                <!-- SCORE-6: the export score, outside the SBOM-only form so another BOM type
                     hides it (v-show) instead of unmounting it: back on SBOM the same report is
                     there and nothing is sent again (D-10). -->
                <div v-if="sbomScoreRequested" v-show="releaseSbomScoreShown" style="margin-top: 12px;">
                    <div v-if="releaseSbomScoreOptionsChanged" data-testid="release-sbom-score-stale"
                        style="color: #999; font-size: 12px; margin-bottom: 6px;">
                        Options changed; check again
                    </div>
                    <div data-testid="release-sbom-score-note"
                        style="color: #999; font-size: 12px; margin-bottom: 6px;">
                        This checks the document this dialog would export. It is not the SBOM of a regulatory package; a package is checked when its draft is rebuilt.
                    </div>
                    <sbom-score-panel
                        :key="sbomScoreRun"
                        v-model:pending="sbomScorePending"
                        :load="loadReleaseSbomScore"
                        file-kind="release"
                        :file-id="updatedRelease.uuid" />
                </div>
            </n-modal>
            <n-modal
                v-model:show="bulkModalOpen"
                preset="card"
                style="width: 720px;"
                :mask-closable="!bulk.submitting.value"
                :closable="!bulk.submitting.value"
                :close-on-esc="!bulk.submitting.value"
                :title="bulkModalTitle">
                <!-- COMPOSE: the support half (ORGANIZATION WRITE) and the Missing hashes half
                     (COMPONENT WRITE, FDAW-14 3.9) -->
                <!-- A radio row rather than n-tabs: the page's own tab set is the first n-tabs. -->
                <n-radio-group v-if="bulkStage === 'compose'" v-model:value="bulkTab" size="small"
                    style="margin-bottom: 12px;" data-testid="bulk-half">
                    <n-radio-button value="support" label="Support" />
                    <n-radio-button value="hashes" label="Missing hashes" data-testid="bulk-missing-hashes-tab" />
                    <n-radio-button value="supplier" label="Supplier" data-testid="bulk-supplier-tab" />
                </n-radio-group>
                <div v-if="bulkStage === 'compose' && bulkTab === 'hashes'">
                    <missing-hashes-panel v-if="updatedRelease?.uuid" :release-uuid="updatedRelease.uuid" :preferred-head="bulkHashesHead" @done="onHashesDone" />
                </div>
                <div v-if="bulkStage === 'compose' && bulkTab === 'support'">
                    <n-alert v-if="!canWriteOrg" type="info" :show-icon="true" style="margin-bottom: 12px;"
                        data-testid="bulk-support-org-write">
                        {{ BULK_ASSESSMENT_ORG_WRITE_SENTENCE }}
                    </n-alert>
                    <n-alert type="warning" :show-icon="true" style="margin-bottom: 12px;">
                        This writes the same attestation to every component matching the
                        current filter. There is no bulk undo: correcting it means
                        withdrawing each component individually, and a withdrawn claim stays
                        on the record.
                    </n-alert>
                    <div style="margin-bottom: 12px;" data-testid="bulk-support-gaps-link">
                        To see what each component is missing and assess them one by one,
                        <n-button text type="primary" :disabled="bulk.collecting.value || bulk.submitting.value"
                            @click="openGapsFromBulk">open the Gaps view</n-button>.
                    </div>
                    <!-- Frozen during the walk: the collect is awaited over many round
                         trips while this stage stays mounted, so an edit made after the
                         click would be written by a confirmation the operator already
                         approved against different values. -->
                    <n-form label-placement="top" :disabled="bulk.collecting.value || !canWriteOrg">
                        <n-form-item label="Components">
                            <n-radio-group v-model:value="bulkSelector.form" size="small"
                                data-testid="bulk-selector-form">
                                <n-radio-button v-for="o in SELECTOR_FORM_OPTIONS" :key="o.value"
                                    :value="o.value" :label="o.label" />
                            </n-radio-group>
                        </n-form-item>
                        <bulk-ecosystem-fields :choice="bulkSelector" :rows="bulkNeedsRows" where="release"
                            :disabled="bulk.collecting.value || !canWriteOrg" />
                        <n-form-item v-if="bulkSelector.form !== 'EXPLICIT'" label="Scope">
                            <n-radio-group v-model:value="bulkSelector.scope" size="small"
                                data-testid="bulk-selector-scope">
                                <n-radio v-for="o in SELECTOR_SCOPE_OPTIONS" :key="o.value" :value="o.value"
                                    :label="o.label" />
                            </n-radio-group>
                        </n-form-item>
                        <!-- What still needs a support fact in this release, by the kind the form makes (FDAW-171 3.4). -->
                        <bulk-needs-list :summary="bulkSupportNeeds" :loading="bulkNeedsLoading"
                            :error="bulkNeedsError" :too-many="bulkNeeds?.tooMany === true"
                            :other="bulkSupportOtherLine" :note="bulkSupportNeedsNote" />
                        <n-form-item label="Level of support">
                            <n-select v-model:value="bulkForm.levelOfSupport" clearable
                                :options="LEVEL_OF_SUPPORT_OPTIONS" placeholder="Choose a level (optional)" />
                        </n-form-item>
                        <n-form-item :label="SUPPORT_PARTY_LABEL" :feedback="SUPPORT_PARTY_HELP">
                            <n-select v-model:value="bulkForm.party" clearable
                                :options="PARTY_OPTIONS" placeholder="Choose (optional)" />
                        </n-form-item>
                        <div data-testid="bulk-text-legend" style="font-size: 12px; color: #8a8a8a; margin-bottom: 8px;">
                            {{ BULK_TEXT_LEGEND }}</div>
                        <n-form-item :feedback="SUPPORT_JUSTIFICATION_HELP">
                            <template #label><bulk-text-label name="Justification" kind="EXPORTED" /></template>
                            <n-input v-model:value="bulkForm.justification" type="textarea"
                                :rows="3"
                                placeholder="Must be true of EVERY component in the selection." />
                        </n-form-item>
                        <n-form-item label="End of support (optional)">
                            <n-radio-group v-model:value="bulkForm.endOfSupportMode" size="small"
                                data-testid="bulk-eos-mode">
                                <n-radio value="DATE" label="Date" />
                                <n-radio value="UNKNOWN" label="Justified unknown" />
                            </n-radio-group>
                        </n-form-item>
                        <n-form-item v-if="bulkForm.endOfSupportMode !== 'UNKNOWN'" :show-label="false">
                            <n-date-picker v-model:formatted-value="bulkForm.endOfSupportDate"
                                value-format="yyyy-MM-dd" type="date" clearable
                                style="width: 100%;" />
                        </n-form-item>
                        <template v-else>
                            <n-form-item label="Why the end-of-support date cannot be given">
                                <n-select v-model:value="bulkForm.endOfSupportUnknownCode"
                                    :options="END_OF_SUPPORT_UNKNOWN_OPTIONS" placeholder="Choose a reason" />
                            </n-form-item>
                            <n-form-item :show-require-mark="bulkForm.endOfSupportUnknownCode === 'OTHER'"
                                :feedback="EOS_UNKNOWN_TEXT_HELP">
                                <template #label>
                                    <bulk-text-label name="Explanation (required for Other)" kind="KEPT" /></template>
                                <n-input v-model:value="bulkForm.endOfSupportUnknownText" type="textarea" :rows="2" />
                            </n-form-item>
                        </template>
                        <n-alert v-if="bulkForm.endOfSupportMode !== 'UNKNOWN' && bulkForm.endOfSupportDate" type="warning"
                            :show-icon="false" style="font-size: 12px; margin-bottom: 12px;">
                            This one date will be published as a manufacturer-stated
                            end-of-support fact for every component in the selection, and it
                            drives each component's derived support status and device-risk
                            verdict. Only set it if it is true of all of them.
                        </n-alert>
                        <n-form-item show-require-mark :feedback="SUPPORT_REASON_HELP">
                            <template #label><bulk-text-label name="Audit note (required)" kind="AUDIT" /></template>
                            <n-input v-model:value="bulkForm.reason"
                                placeholder="Why this batch is being written." />
                        </n-form-item>
                    </n-form>
                    <!-- Errors only after Review (FDAW-171 3.4, item 12); once shown they follow the form live. -->
                    <template v-if="bulkAttempted">
                        <n-alert v-for="e in bulkErrors" :key="e" type="error" :show-icon="false"
                            style="margin-top: 8px; font-size: 12px;">{{ e }}</n-alert>
                    </template>
                    <n-alert v-if="bulk.error.value" type="error" :show-icon="true"
                        style="margin-top: 8px;">{{ bulk.error.value }}</n-alert>
                </div>

                <!-- CONFIRM of the Supplier half: the server's count, then one sweep -->
                <div v-else-if="bulkStage === 'confirm' && bulkTab === 'supplier'">
                    <n-alert :type="bulkSelectorCount?.overCap ? 'error' : 'warning'" :show-icon="true"
                        style="margin-bottom: 12px;">
                        <div style="font-size: 14px; font-weight: 600;" data-testid="bulk-selector-count">
                            {{ bulkSupplierCountLine }}
                        </div>
                        <div v-if="bulkSelectorCount && !bulkSelectorCount.overCap && bulkSelectorCount.matched > 0"
                            style="font-size: 12px; color: #8a8a8a;" data-testid="bulk-selector-skip-note">
                            {{ selectorSkipNote('supplier') }}
                        </div>
                        <div style="font-size: 12px; margin-top: 6px;">
                            Selector <strong>{{ bulkSupplierSelector.form === 'TYPE' ? 'ecosystem' : 'namespace' }}
                                {{ selectorLabel(bulkSupplierSelector) }}</strong>,
                            matched in this release. The supplier applies to those components in every release
                            that holds them. There is no bulk undo.
                        </div>
                    </n-alert>
                    <n-alert type="default" :show-icon="false" style="font-size: 12px;" data-testid="bulk-supplier-writing">
                        Writing: supplier <strong>"{{ bulkSupplierForm.supplier }}"</strong>
                        on each matching component that has no supplier entered by a person or a rule; it replaces the supplier the SBOM
                        states.
                        <div style="margin-top: 4px;">
                            Audit reason (not exported):
                            <strong>"{{ bulkSupplierForm.reason || '(none)' }}"</strong>
                        </div>
                    </n-alert>
                </div>
                <!-- CONFIRM: the count alone cannot catch a filter that silently reset -->
                <div v-else-if="bulkStage === 'confirm' && bulkSelector.form !== 'EXPLICIT'">
                    <n-alert :type="bulkSelectorCount?.overCap ? 'error' : 'warning'" :show-icon="true"
                        style="margin-bottom: 12px;">
                        <div style="font-size: 14px; font-weight: 600;" data-testid="bulk-selector-count">
                            {{ bulkSelectorCountLine }}
                        </div>
                        <div v-if="bulkSelectorCount && !bulkSelectorCount.overCap && bulkSelectorCount.matched > 0"
                            style="font-size: 12px; color: #8a8a8a;" data-testid="bulk-selector-skip-note">
                            {{ selectorSkipNote('support', bulkSupportKind) }}
                        </div>
                        <div style="font-size: 12px; margin-top: 6px;">
                            Selector <strong>{{ bulkSelector.form === 'TYPE' ? 'ecosystem' : 'namespace' }}
                                {{ selectorLabel(bulkSelector) }}</strong>,
                            {{ bulkSelector.scope === 'RELEASE' ? 'in this release'
                                : 'across the organization, every product' }}.
                            There is no bulk undo.
                        </div>
                    </n-alert>
                    <n-alert type="default" :show-icon="false" style="font-size: 12px;">
                        Writing: level
                        <strong>{{ levelOfSupportLabel(bulkForm.levelOfSupport) }}</strong>;
                        justification <strong>"{{ bulkForm.justification || '(none)' }}"</strong>;
                        whose component
                        <strong>{{ partyLabel(bulkForm.party) }}</strong>
                        <span v-if="bulkForm.endOfSupportMode === 'UNKNOWN'">; end of support not available
                            (<strong>{{ justifiedUnknownLabel(bulkForm.endOfSupportUnknownCode) }}</strong>)</span>
                        <span v-else-if="bulkForm.endOfSupportDate">; end of support
                            <strong>{{ bulkForm.endOfSupportDate }}</strong></span>.
                        <div style="margin-top: 4px;">
                            Audit reason (not exported):
                            <strong>"{{ bulkForm.reason }}"</strong>
                        </div>
                    </n-alert>
                </div>
                <div v-else-if="bulkStage === 'confirm'">
                    <n-alert type="warning" :show-icon="true" style="margin-bottom: 12px;">
                        <div style="font-size: 14px; font-weight: 600;" data-testid="bulk-confirm-count">
                            <template v-if="bulkSupportKind === 'END_OF_SUPPORT'">{{ bulkEosCountLine }}</template>
                            <template v-else>{{ bulkForecast.write }} of {{ bulkCollected.backlogTotal }}
                                components will be attested.</template>
                        </div>
                        <div v-if="bulkConfirmSkips" style="font-size: 12px; margin-top: 6px;" data-testid="bulk-confirm-skips">
                            {{ bulkConfirmSkips }}
                        </div>
                        <div v-if="bulkConfirmWithdrawn" style="font-size: 12px; margin-top: 6px;" data-testid="bulk-confirm-withdrawn">
                            {{ bulkConfirmWithdrawn }}
                        </div>
                        <div style="font-size: 12px; margin-top: 6px;">
                            Filter <strong>{{ bulkAppliedLabel }}</strong><span
                                v-if="bulkCollected.gap" data-testid="bulk-confirm-gap">, group
                                <strong>{{ bulkCollected.gapLabel }}</strong></span><span
                                v-if="bulkCollected.search">, search
                                <strong>"{{ bulkCollected.search }}"</strong></span>.
                            There is no bulk undo.
                        </div>
                    </n-alert>
                    <div style="font-size: 12px; margin-bottom: 6px;">Including:</div>
                    <ul style="font-size: 12px; margin: 0 0 12px 18px;">
                        <li v-for="c in bulkCollected.sample" :key="c.uuid">
                            {{ c.name }} {{ c.version }}
                        </li>
                        <li v-if="bulkCollected.ids.length > bulkCollected.sample.length">
                            and {{ bulkCollected.ids.length - bulkCollected.sample.length }} more
                        </li>
                    </ul>
                    <n-alert type="default" :show-icon="false" style="font-size: 12px;">
                        Writing: level
                        <strong>{{ levelOfSupportLabel(bulkForm.levelOfSupport) }}</strong>;
                        justification <strong>"{{ bulkForm.justification || '(none)' }}"</strong>;
                        whose component
                        <strong>{{ partyLabel(bulkForm.party) }}</strong>
                        <span v-if="bulkForm.endOfSupportMode === 'UNKNOWN'">; end of support not available
                            (<strong>{{ justifiedUnknownLabel(bulkForm.endOfSupportUnknownCode) }}</strong>)</span>
                        <span v-else-if="bulkForm.endOfSupportDate">; end of support
                            <strong>{{ bulkForm.endOfSupportDate }}</strong></span>.
                        <div style="margin-top: 4px;">
                            Audit reason (not exported):
                            <strong>"{{ bulkForm.reason }}"</strong>
                        </div>
                    </n-alert>
                    <div v-if="bulk.submitting.value" style="margin-top: 12px;">
                        <n-progress type="line" :percentage="bulkPercent" />
                        <div style="font-size: 12px;">
                            {{ bulk.progress.value }} of {{ bulkCollected.ids.length }} sent.
                            Everything already sent has been written and cannot be recalled.
                        </div>
                    </div>
                </div>

                <!-- DONE: grouped by what the operator must DO about it -->
                <div v-else-if="bulkStage === 'done' && bulkResult">
                    <n-alert
                        :type="bulkResult.failed || bulkResult.aborted ? 'warning' : 'success'"
                        :show-icon="true">
                        <span data-testid="bulk-result-counts">{{ bulkResult.matched }} matched,
                            {{ bulkResult.applied }} {{ bulkResultHalf === 'supplier' ? 'assigned a supplier' : 'attested' }}.</span>
                        <span v-if="bulkResult.skippedRoot">
                            {{ ' ' }}{{ bulkResult.skippedRoot }} skipped as the release's own
                            {{ bulkResult.skippedRoot === 1 ? 'component' : 'components' }}.</span>
                        <span v-if="bulkResult.skippedAttested && !bulkResult.concurrentWriteDetected" data-testid="bulk-result-skipped-attested">{{ ' ' }}{{ bulkResult.skippedAttested }} skipped: already attested.</span>
                        <span v-if="bulkResult.skippedHasEndOfSupport">
                            {{ ' ' }}{{ bulkResult.skippedHasEndOfSupport }} skipped: already hold an end of support.</span>
                        <span v-if="bulkResult.skippedHasSupplier">{{ ' ' }}{{ bulkResult.skippedHasSupplier }} skipped: already have a supplier entered by a person or a rule.</span>
                        <span v-if="bulkResult.failed">{{ ' ' }}{{ bulkResult.failed }} failed.</span>
                        <div v-if="bulkResult.bulkActs.length" style="font-size: 12px; margin-top: 4px;"
                            data-testid="bulk-result-act" :data-bulk-acts="bulkResult.bulkActs.join(',')">
                            {{ bulkResult.bulkActs.length > 1 ? `Recorded as ${bulkResult.bulkActs.length} bulk changes.` : 'Recorded as one bulk change.' }}
                        </div>
                        <div v-if="bulkResultWithdrawn" style="font-size: 12px; margin-top: 4px;" data-testid="bulk-result-withdrawn">{{ bulkResultWithdrawn }}</div>
                    </n-alert>
                    <!-- Not hidden: on a fresh UNATTESTED walk this should be zero, so a
                         non-zero count means a colleague attested one of these between the
                         walk and the write. -->
                    <n-alert v-if="bulkResult.concurrentWriteDetected" type="warning"
                        :show-icon="true" style="margin-top: 8px; font-size: 12px;">
                        {{ bulkResult.skippedAttested }} were skipped because they had already
                        been attested. They were undisclosed when this sweep started, so
                        somebody else recorded them while it ran. Their attestations were left
                        untouched.
                    </n-alert>
                    <n-alert v-if="bulkResult.stoppedEarly" type="warning" :show-icon="true"
                        style="margin-top: 8px; font-size: 12px;">
                        Stopped after the batch in flight. Re-running the same sweep is safe:
                        components already attested are skipped, not rewritten.
                    </n-alert>
                    <n-alert v-if="bulkResult.error" type="error" :show-icon="true"
                        style="margin-top: 8px; font-size: 12px;">
                        {{ bulkResult.error }}
                        <span v-if="bulkResult.retryable">Re-running the same sweep is safe
                            and completes the remainder.</span>
                    </n-alert>
                    <!-- The counters stopped summing: the server returned an outcome this
                         build does not know. Reported, because the alternative is "0
                         attested" over components that were in fact written. -->
                    <n-alert v-if="bulkResult.unknownOutcomes" type="warning" :show-icon="true"
                        style="margin-top: 8px; font-size: 12px;">
                        Some components came back with a result this version cannot
                        interpret ({{ bulkResult.unknownOutcomes }} of them), so they are
                        counted in none of the totals above. Check those components before
                        relying on this sweep.
                    </n-alert>
                    <!-- Every entry that was not written, by name and reason. Items are
                         collapsed: a closed item's body is not rendered, so a 5,000-line list
                         costs nothing until the operator opens it. Interpolation only, never raw HTML: the
                         names and messages come from the SBOM and the server. -->
                    <div v-if="bulkNotWritten.length" style="margin-top: 10px;">
                        <div style="font-size: 12px; font-weight: 600;">Not written</div>
                        <n-collapse style="font-size: 12px; margin-top: 4px;">
                            <n-collapse-item v-for="g in bulkNotWritten" :key="g.reason"
                                :name="g.reason" :title="g.title">
                                <p style="font-size: 12px; margin: 0 0 4px 0;">{{ g.explanation }}</p>
                                <ul style="font-size: 12px; margin: 0 0 0 18px;">
                                    <li v-for="e in g.entries" :key="e.uuid + e.label">
                                        {{ e.label }}<span v-if="e.detail"> &mdash; {{ e.detail }}</span>
                                    </li>
                                </ul>
                            </n-collapse-item>
                        </n-collapse>
                    </div>
                    <div v-if="bulkResult.failed" style="margin-top: 10px;">
                        <div style="font-size: 12px; font-weight: 600;">Failures</div>
                        <ul style="font-size: 12px; margin: 4px 0 0 18px;">
                            <li v-for="(count, message) in bulkFailureGroups" :key="message">
                                {{ message }} &times; {{ count }}
                            </li>
                        </ul>
                    </div>
                </div>

                <!-- The Supplier half (FDAW-15 3.6): the two selector forms only, one supplier sweep
                     recorded as one SUPPLIER act; organization write, like the support half. -->
                <div v-if="bulkStage === 'compose' && bulkTab === 'supplier'">
                    <n-alert v-if="!canWriteOrg" type="info" :show-icon="true" style="margin-bottom: 12px;"
                        data-testid="bulk-supplier-org-write">
                        {{ BULK_SUPPLIER_ORG_WRITE_SENTENCE }}
                    </n-alert>
                    <n-alert type="warning" :show-icon="true" style="margin-bottom: 12px;"
                        data-testid="bulk-supplier-effect">
                        {{ SUPPLIER_SWEEP_EFFECT_TEXT }}
                    </n-alert>
                    <n-form label-placement="top" :disabled="bulkSupplierCounting || !canWriteOrg">
                        <n-form-item label="Components">
                            <n-radio-group v-model:value="bulkSupplierSelector.form" size="small"
                                data-testid="bulk-supplier-selector-form">
                                <n-radio-button v-for="o in SUPPLIER_SELECTOR_FORM_OPTIONS" :key="o.value"
                                    :value="o.value" :label="o.label" />
                            </n-radio-group>
                        </n-form-item>
                        <bulk-ecosystem-fields :choice="bulkSupplierSelector" :rows="bulkNeedsRows" where="release"
                            :disabled="bulkSupplierCounting || !canWriteOrg" />
                        <n-form-item label="Scope">
                            <n-radio-group v-model:value="bulkSupplierSelector.scope" size="small">
                                <n-radio v-for="o in SUPPLIER_SCOPE_OPTIONS" :key="o.value" :value="o.value"
                                    :label="o.label" />
                            </n-radio-group>
                        </n-form-item>
                        <n-alert type="info" :show-icon="true" style="margin-bottom: 12px;"
                            data-testid="bulk-supplier-make-rule">
                            {{ SUPPLIER_ORG_SCOPE_TEXT }}
                            <router-link
                                :to="{ name: 'OrgSettings', params: { orguuid: updatedRelease.orgDetails.uuid }, query: { tab: 'sbomRules' } }">
                                <n-button size="small" data-testid="bulk-supplier-make-rule-link">Make it a rule</n-button>
                            </router-link>
                        </n-alert>
                        <bulk-needs-list :summary="bulkSupplierNeeds" :loading="bulkNeedsLoading"
                            :error="bulkNeedsError" :too-many="bulkNeeds?.tooMany === true"
                            :note="bulkSupplierNeedsNote" />
                        <div data-testid="bulk-text-legend" style="font-size: 12px; color: #8a8a8a; margin-bottom: 8px;">
                            {{ BULK_TEXT_LEGEND }}</div>
                        <n-form-item show-require-mark :feedback="SUPPLIER_VALUE_HELP">
                            <template #label><bulk-text-label name="Supplier" kind="EXPORTED" /></template>
                            <n-input v-model:value="bulkSupplierForm.supplier" :maxlength="SUPPLIER_MAX_LENGTH"
                                data-testid="bulk-supplier-value" placeholder="The third-party supplier's name" />
                        </n-form-item>
                        <n-form-item :feedback="SUPPLIER_REASON_HELP">
                            <template #label><bulk-text-label name="Audit note (optional)" kind="AUDIT" /></template>
                            <n-input v-model:value="bulkSupplierForm.reason" :maxlength="SUPPLIER_REASON_MAX_LENGTH"
                                placeholder="Why this batch is being written." />
                        </n-form-item>
                    </n-form>
                    <template v-if="bulkSupplierAttempted">
                        <n-alert v-for="e in bulkSupplierErrors" :key="e" type="error" :show-icon="false"
                            style="margin-top: 8px; font-size: 12px;">{{ e }}</n-alert>
                    </template>
                    <n-alert v-if="bulk.error.value" type="error" :show-icon="true"
                        style="margin-top: 8px;">{{ bulk.error.value }}</n-alert>
                </div>
                <template #footer>
                    <!-- A plain flex div, not n-space (FDAW-170): naive-ui 2.45.x NSpace gives every child wrapper the
                         same key, and Vue's keyed diff then leaves dead buttons behind when two v-if buttons leave
                         together (Review selection -> Back left a second, dead Review selection). -->
                    <div class="bulk-modal-footer" data-testid="bulk-footer">
                        <n-button size="small" :disabled="bulk.submitting.value"
                            @click="bulkModalOpen = false">
                            {{ bulkStage === 'done' || (bulkTab === 'hashes' && bulkHashesDone) ? 'Close' : 'Cancel' }}
                        </n-button>
                        <n-button v-if="bulkStage === 'compose' && bulkTab === 'support'" size="small" type="primary"
                            :disabled="bulk.collecting.value || !canWriteOrg"
                            :loading="bulk.collecting.value"
                            data-testid="bulk-support-review"
                            @click="collectBulkTargets">Review selection</n-button>
                        <n-button v-if="bulkStage === 'compose' && bulkTab === 'supplier'" size="small" type="primary"
                            :disabled="bulkSupplierCounting || !canWriteOrg"
                            :loading="bulkSupplierCounting"
                            data-testid="bulk-supplier-review"
                            @click="collectSupplierCount">Review selection</n-button>
                        <n-button v-if="bulkStage === 'confirm' && !bulk.submitting.value"
                            size="small" @click="bulkBackToCompose">Back</n-button>
                        <n-button v-if="bulkStage === 'confirm' && bulkTab === 'supplier'" size="small" type="error"
                            :disabled="bulk.submitting.value || bulkSupplierErrors.length > 0 || !canWriteOrg
                                || !bulkSelectorCount || bulkSelectorCount.overCap || !bulkSelectorCount.matched"
                            :loading="bulk.submitting.value"
                            data-testid="bulk-supplier-confirm"
                            @click="runBulkSupplier">
                            {{ bulkConfirmLabel('Assign to', bulkSelectorCount?.matched) }}</n-button>
                        <n-button v-if="bulkStage === 'confirm' && bulkTab !== 'supplier'" size="small" type="error"
                            :disabled="bulk.submitting.value || bulkErrors.length > 0
                                || (bulkSelector.form === 'EXPLICIT' ? !bulkForecast.write
                                    : (!bulkSelectorCount || bulkSelectorCount.overCap || !bulkSelectorCount.matched))"
                            :loading="bulk.submitting.value"
                            data-testid="bulk-confirm"
                            @click="runBulkAttest">
                            <template v-if="bulkSelector.form === 'EXPLICIT'">
                                {{ bulkConfirmLabel('Attest', bulkForecast.write) }}</template>
                            <template v-else>{{ bulkConfirmLabel('Apply to', bulkSelectorCount?.matched) }}</template>
                        </n-button>
                        <n-button v-if="bulkStage === 'confirm' && bulk.submitting.value
                                && bulkSelector.form === 'EXPLICIT'"
                            size="small" @click="bulk.requestCancel()">Stop after this batch</n-button>
                    </div>
                </template>
            </n-modal>
            <n-modal
                v-model:show="attestModalOpen"
                preset="card"
                style="width: 640px;"
                :title="attestTarget?.kind === 'vendored' ? 'Record support attestation (vendored component)'
                    : 'Record support attestation'">
                <div v-if="attestLoading"><n-spin size="small" /> Loading current attestation...</div>
                <div v-else>
                    <n-alert v-if="attestForm.isUnRetract()" type="warning" :show-icon="true"
                        style="margin-bottom: 12px;">
                        This attestation was withdrawn. Saving re-asserts it, so a reason is
                        required -- the audit row is the only record that the withdrawal was
                        reversed.
                    </n-alert>

                    <n-form-item label="Level of support">
                        <!-- Not clearable: the mutation has no way to remove a recorded
                             level, so an x here would be a gesture the system cannot
                             perform -- it emptied the box, sent nothing, and reported
                             success. -->
                        <n-select v-model:value="attestForm.form.levelOfSupport"
                            :options="LEVEL_OF_SUPPORT_OPTIONS" placeholder="Choose a level" />
                    </n-form-item>
                    <n-form-item :label="SUPPORT_PARTY_LABEL" :feedback="SUPPORT_PARTY_HELP">
                        <n-select v-model:value="attestForm.form.party"
                            :options="PARTY_OPTIONS" placeholder="Choose (optional)" />
                    </n-form-item>
                    <n-form-item label="Justification (basis for the claim -- exported)">
                        <n-input v-model:value="attestForm.form.justification" type="textarea"
                            :rows="3"
                            placeholder="What you checked and what you found." />
                    </n-form-item>

                    <!-- Notes live WITH their date, because that is where the server stores
                         them: supportNotes is written onto the milestones being staged, and
                         a milestone's notes are the evidence for that date. A single
                         component-level box was a lie about the storage model -- a
                         notes-only edit went nowhere, and notes saved with one date landed
                         on that milestone alone. -->
                    <!-- End of support is a date OR a justified unknown (FDAW-14 3.9). -->
                    <n-form-item label="End of support is">
                        <n-radio-group v-model:value="attestForm.form.endOfSupportMode" size="small"
                            data-testid="attest-eos-mode">
                            <n-radio value="DATE" label="Date" />
                            <n-radio value="UNKNOWN" label="Justified unknown" />
                        </n-radio-group>
                    </n-form-item>
                    <template v-if="attestForm.form.endOfSupportMode === 'UNKNOWN'">
                        <n-alert v-if="attestForm.replacesDate()" type="warning" :show-icon="true"
                            style="margin-bottom: 12px;" data-testid="attest-replace-date">
                            Replace the date {{ attestForm.form.endOfSupportDate }} with a justified unknown
                        </n-alert>
                        <n-form-item label="Why the end-of-support date cannot be given">
                            <n-select v-model:value="attestForm.form.endOfSupportUnknownCode"
                                :options="END_OF_SUPPORT_UNKNOWN_OPTIONS" placeholder="Choose a reason" />
                        </n-form-item>
                        <n-form-item label="Explanation (required for Other; stays in ReARM)">
                            <n-input v-model:value="attestForm.form.endOfSupportUnknownText" type="textarea" :rows="2" />
                        </n-form-item>
                    </template>
                    <n-form-item v-for="m in MILESTONE_FIELDS.filter(x => x.type !== 'END_OF_SUPPORT'
                            || attestForm.form.endOfSupportMode !== 'UNKNOWN')" :key="m.type" :label="m.label">
                        <n-space vertical style="width: 100%;">
                            <n-date-picker
                                v-model:formatted-value="attestForm.form[m.field]"
                                value-format="yyyy-MM-dd" type="date" clearable
                                style="width: 100%;" :placeholder="'YYYY-MM-DD'" />
                            <n-input v-model:value="attestForm.form.milestoneNotes[m.type]"
                                type="textarea" :rows="2"
                                :placeholder="'What you checked for this date (internal, never exported)'" />
                        </n-space>
                    </n-form-item>

                    <!-- Confirm-or-revise. The stored basis was written for the dates that
                         were there at the time; moving one leaves it vouching for a claim it
                         was never about. -->
                    <n-alert v-if="attestForm.needsJustificationDecision()" type="warning"
                        :show-icon="true" style="margin-bottom: 12px;">
                        A date changed. Does the recorded basis still hold?
                        <n-button size="tiny" style="margin-left: 8px;"
                            @click="attestForm.confirmJustification()">
                            It still holds
                        </n-button>
                        <span style="margin-left: 8px; font-size: 12px;">
                            or edit the justification above to revise it.
                        </span>
                    </n-alert>

                    <n-form-item v-if="attestForm.isUnRetract()
                        || attestForm.form.clearJustification
                        || attestForm.form.clearEndOfSupportUnknown
                        || attestForm.replacesDate()
                        || attestForm.form.clearMilestones.length"
                        label="Reason for this edit (audit only, never exported)">
                        <n-input v-model:value="attestForm.form.reason"
                            placeholder="Why this change is being made." />
                    </n-form-item>

                    <!-- SEPARATE REGION, and deliberately far from the clear controls below.
                         This RECORDS a basis and nothing else; clearing REMOVES one. They
                         look alike in the data and are opposites in meaning. -->
                    <n-card size="small" title="Assessed, nothing published"
                        style="margin-top: 16px;">
                        <div style="font-size: 12px; margin-bottom: 8px;">
                            Use when you asked and the supplier would not state a level. This
                            records your basis alone -- no level, no dates -- which is a
                            complete disclosure of what you actually know.
                        </div>
                        <!-- Only offered where it can honour that promise. A recorded level
                             cannot be removed at all, and blanking a field here means
                             "leave it alone", so on an attested row this would publish the
                             old level against a basis written to mean the opposite. -->
                        <n-alert v-if="!attestForm.canUseNothingPublished()" type="warning"
                            :show-icon="false" style="font-size: 12px;">
                            Not available here: this component already has a recorded level or
                            dates, and those cannot be removed by this action. Change the
                            level above, or use "Remove recorded values" for the dates.
                        </n-alert>
                        <n-input-group>
                            <n-input v-model:value="attestNothingPublishedText"
                                :disabled="!attestForm.canUseNothingPublished()"
                                placeholder="e.g. supplier declined to state a support level" />
                            <n-button
                                :disabled="!attestNothingPublishedText.trim()
                                    || !attestForm.canUseNothingPublished()"
                                @click="applyNothingPublished">Replace form with this</n-button>
                        </n-input-group>
                    </n-card>

                    <n-card size="small" title="Remove recorded values"
                        style="margin-top: 24px;">
                        <div style="font-size: 12px; margin-bottom: 8px;">
                            Removing is destructive and needs a reason above.
                        </div>
                        <n-checkbox v-model:checked="attestForm.form.clearJustification">
                            Clear the justification
                        </n-checkbox>
                        <n-checkbox v-model:checked="attestForm.form.clearEndOfSupportUnknown"
                            data-testid="attest-clear-unknown" style="margin-left: 12px;">
                            Clear the justified unknown
                        </n-checkbox>
                        <n-form-item label="Clear dates" style="margin-top: 8px;">
                            <n-select v-model:value="attestForm.form.clearMilestones"
                                multiple clearable :options="MILESTONE_CLEAR_OPTIONS"
                                placeholder="None" />
                        </n-form-item>
                    </n-card>

                </div>
                <template #footer>
                    <!-- WHY SAVE IS DISABLED, AT THE BUTTON.
                         MOVED here from the end of the modal BODY, not added: errors() has
                         always been rendered, as n-alerts after the last card. The body
                         scrolls and the footer does not, so on a form this long they sat
                         below the fold -- an operator met a dead Save with the explanation
                         off screen. In the walkthrough two gates were unmet at once (the
                         mandatory re-assert reason, and the unacknowledged "does the recorded
                         basis still hold?" prompt), so filling only the first left Save just
                         as dead with no visible reason. Board t20260909-061338-23148.
                         A requirement stated only where the operator is not looking is not
                         stated -- but stating it TWICE is its own confusion, so there is one
                         renderer and it is this one. -->
                    <!-- FDAW-161 3.8: a warning, not an error; the single write is saved as entered -->
                    <n-alert v-if="attestForm.claimConflict()" type="warning" :show-icon="true"
                        data-testid="attest-claim-conflict" style="margin-bottom: 12px;">
                        {{ SUPPORT_CLAIM_CONFLICT_WARNING }}
                    </n-alert>
                    <div v-if="!attestLoading && !attestSaving && attestForm.errors().length"
                        style="margin-bottom: 8px; font-size: 12px; color: #d03050;
                               text-align: left; max-width: 560px;">
                        <div v-for="e in attestForm.errors()" :key="e"
                            style="margin-bottom: 2px;">{{ e }}</div>
                    </div>
                    <n-space justify="end">
                        <n-button size="small" @click="cancelAttest">Cancel</n-button>
                        <n-button size="small" type="primary"
                            :disabled="attestLoading || attestSaving
                                || !attestForm.canSubmit()"
                            :loading="attestSaving"
                            @click="saveAttestation">Save</n-button>
                    </n-space>
                </template>
            </n-modal>
            <!-- Component overlay editor (FDAW-15 3.6): read-only with the sentence, no Save, for a
                 caller without organization write. Text bindings only: every value is the server's. -->
            <n-modal
                v-model:show="overlayModalOpen"
                preset="card"
                style="width: 560px;"
                title="Supplier and licence"
                data-testid="overlay-editor">
                <div v-if="overlayLoading"><n-spin size="small" /> Loading the stored supplier and licence...</div>
                <div v-else>
                    <n-alert v-if="overlayAccess.readOnly" type="info" :show-icon="true" style="margin-bottom: 12px;"
                        data-testid="overlay-org-write">
                        {{ overlayAccess.sentence }}
                    </n-alert>
                    <div style="font-size: 12px; color: #666; margin-bottom: 8px;" data-testid="overlay-precedence">
                        {{ OVERLAY_PRECEDENCE_SENTENCE }}</div>
                    <n-form label-placement="top" :disabled="overlayAccess.readOnly">
                        <n-form-item label="Third-party supplier">
                            <div style="width: 100%;">
                                <div style="display: flex; align-items: center;">
                                    <n-input v-model:value="overlayForm.supplier" :maxlength="OVERLAY_SUPPLIER_MAX_LENGTH" />
                                    <n-tag v-if="overlayStored?.supplierBulkAct" size="small" style="margin-left: 6px;"
                                        data-testid="overlay-supplier-bulk">bulk</n-tag>
                                </div>
                                <RuleValueLine :rule-overlay="overlayRuleOverlay" field="SUPPLIER"
                                    :manual="overlayStored?.supplier" />
                                <DocumentValueLine :values="overlayDocumentValues" field="suppliers" />
                            </div>
                        </n-form-item>
                        <n-form-item label="Third-party licence (SPDX expression)">
                            <div style="width: 100%;">
                                <n-input v-model:value="overlayForm.licence" :maxlength="OVERLAY_LICENCE_MAX_LENGTH"
                                    placeholder="e.g. MIT OR Apache-2.0" />
                                <DocumentValueLine :values="overlayDocumentValues" field="licences" />
                            </div>
                        </n-form-item>
                        <!-- FDAW-61 (3.4): the classification, only when the backend served it (not degraded). -->
                        <n-form-item v-if="!overlayDegraded" label="Classification" data-testid="overlay-classification">
                            <div style="width: 100%;">
                                <n-select v-model:value="overlayForm.classification"
                                    :options="OVERLAY_CLASSIFICATION_SELECT_OPTIONS" />
                                <RuleValueLine :rule-overlay="overlayRuleOverlay" field="CLASSIFICATION"
                                    :manual="overlayStored?.classification" />
                            </div>
                        </n-form-item>
                        <n-form-item label="Reason (audit only, never exported)">
                            <n-input v-model:value="overlayForm.reason" type="textarea" :rows="2"
                                :maxlength="OVERLAY_REASON_MAX_LENGTH" />
                        </n-form-item>
                    </n-form>
                    <div v-if="overlayStored?.assertedAt" style="font-size: 12px; color: #999;">
                        Revision {{ overlayStored.revision }}, by {{ overlayStored.assertedByName || 'an unknown user' }}
                        at {{ overlayStored.assertedAt }}
                    </div>
                    <n-alert v-for="e in overlayErrors" :key="e" type="error" :show-icon="false"
                        style="margin-top: 8px; font-size: 12px;">{{ e }}</n-alert>
                </div>
                <template #footer>
                    <n-space justify="end">
                        <n-button size="small" @click="cancelOverlayEditor">
                            {{ overlayAccess.readOnly ? 'Close' : 'Cancel' }}</n-button>
                        <n-button v-if="!overlayAccess.readOnly" size="small" type="primary"
                            :disabled="overlayLoading || overlaySaving || overlayErrors.length > 0
                                || !overlaySendsAnything(overlayForm, overlayStored, overlayDegraded)"
                            :loading="overlaySaving"
                            data-testid="overlay-save"
                            @click="saveOverlay">Save</n-button>
                    </n-space>
                </template>
            </n-modal>
            <!-- Describe a vendored component (FDAW-15 3.6): the identifier the server will mint, the
                 copy source for an enabled editor only (F-17), the node's own name and version on Save. -->
            <n-modal
                v-model:show="vendoredEditorOpen"
                preset="card"
                style="width: 600px;"
                :title="vendoredEditorRow ? 'Describe ' + vendoredLabel(vendoredEditorRow) : 'Describe'"
                data-testid="vendored-editor">
                <div v-if="vendoredEditorLoading"><n-spin size="small" /> Loading the identifier...</div>
                <div v-else-if="vendoredEditorSeed">
                    <n-alert v-if="vendoredEditorSeed.readOnly" type="info" :show-icon="true" style="margin-bottom: 12px;"
                        data-testid="vendored-org-write">
                        {{ VENDORED_ORG_WRITE_SENTENCE }}
                    </n-alert>
                    <div style="font-size: 13px; margin-bottom: 10px; word-break: break-all;"
                        data-testid="vendored-identifier">
                        Identifier: {{ vendoredEditorSeed.identifier }}
                        <div style="font-size: 12px; color: #999;">{{ VENDORED_IDENTIFIER_NOTE }}</div>
                    </div>
                    <div style="font-size: 12px; color: #666; margin-bottom: 8px;" data-testid="vendored-precedence">
                        {{ VENDORED_PRECEDENCE_SENTENCE }}</div>
                    <n-form label-placement="top" :disabled="vendoredEditorSeed.readOnly">
                        <n-form-item v-if="!vendoredEditorSeed.readOnly && vendoredCopyOptions.length"
                            :label="VENDORED_COPY_FROM_LABEL">
                            <n-select :value="vendoredCopyChoice" :options="vendoredCopyOptions" clearable
                                data-testid="vendored-copy-from" @update:value="onVendoredCopyFrom" />
                            <div style="font-size: 12px; color: #999; margin-left: 8px;">{{ VENDORED_COPY_FROM_HINT }}</div>
                        </n-form-item>
                        <n-form-item label="Origin">
                            <n-input v-model:value="vendoredForm.origin" :maxlength="VENDORED_LINE_MAX_LENGTH" />
                        </n-form-item>
                        <n-form-item label="Supplier">
                            <div style="width: 100%;">
                                <n-input v-model:value="vendoredForm.supplier" :maxlength="VENDORED_LINE_MAX_LENGTH" />
                                <DocumentValueLine :values="vendoredEditorSeed.documentValues" field="suppliers" />
                            </div>
                        </n-form-item>
                        <n-form-item label="Licence (SPDX)">
                            <div style="width: 100%;">
                                <n-input v-model:value="vendoredForm.licence" :maxlength="VENDORED_LINE_MAX_LENGTH" />
                                <DocumentValueLine :values="vendoredEditorSeed.documentValues" field="licences" />
                            </div>
                        </n-form-item>
                        <n-form-item label="Description">
                            <div style="width: 100%;">
                                <n-input v-model:value="vendoredForm.description" type="textarea" :rows="3"
                                    :maxlength="VENDORED_TEXT_MAX_LENGTH" />
                                <DocumentValueLine :values="vendoredEditorSeed.documentValues" field="descriptions" />
                            </div>
                        </n-form-item>
                        <n-form-item label="Reason (audit only, never exported)">
                            <n-input v-model:value="vendoredForm.reason" :maxlength="VENDORED_TEXT_MAX_LENGTH" />
                        </n-form-item>
                    </n-form>
                    <template v-if="!vendoredEditorSeed.readOnly">
                        <n-alert v-for="e in vendoredFormErrors" :key="e" type="error" :show-icon="false"
                            style="margin-top: 8px; font-size: 12px;">{{ e }}</n-alert>
                    </template>
                </div>
                <template #footer>
                    <n-space justify="end">
                        <n-button size="small" @click="cancelVendoredDescribe">
                            {{ vendoredEditorSeed?.readOnly ? 'Close' : 'Cancel' }}</n-button>
                        <n-button v-if="vendoredEditorSeed && !vendoredEditorSeed.readOnly" size="small" type="primary"
                            :disabled="vendoredEditorLoading || vendoredEditorSaving || vendoredFormErrors.length > 0
                                || !vendoredFormSends"
                            :loading="vendoredEditorSaving"
                            data-testid="vendored-save"
                            @click="saveVendoredDescription">Save</n-button>
                    </n-space>
                </template>
            </n-modal>
            <!-- Remove a vendored description: a reason and the consequence sentence first (3.10). -->
            <n-modal
                v-model:show="vendoredRemoveOpen"
                preset="card"
                style="width: 560px;"
                title="Remove description"
                data-testid="vendored-remove-dialog">
                <div v-if="vendoredRemoveRow">
                    <n-alert type="warning" :show-icon="true" style="margin-bottom: 12px;"
                        data-testid="vendored-remove-sentence">
                        {{ vendoredRemoveSentence(vendoredRemoveRow) }}
                    </n-alert>
                    <n-form label-placement="top">
                        <n-form-item label="Reason (required; audit only, never exported)">
                            <n-input v-model:value="vendoredRemoveReason" :maxlength="VENDORED_TEXT_MAX_LENGTH"
                                data-testid="vendored-remove-reason" />
                        </n-form-item>
                    </n-form>
                </div>
                <template #footer>
                    <n-space justify="end">
                        <n-button size="small" @click="vendoredRemoveOpen = false">Cancel</n-button>
                        <n-button size="small" type="error"
                            :disabled="vendoredRemoving || !canWriteOrg || !vendoredRemoveReason.trim()"
                            :loading="vendoredRemoving"
                            data-testid="vendored-remove-confirm"
                            @click="confirmVendoredRemove">Remove description</n-button>
                    </n-space>
                </template>
            </n-modal>
            <n-modal
                v-model:show="showDownloadArtifactModal"
                title='Download Artifact'
                preset="dialog"
                :show-icon="false" >
                <n-form-item label="Select Download Type">
                    <n-radio-group v-model:value="downloadType" name="downloadType">
                        <n-radio-button v-if="selectedArtifactForDownload.type === 'BOM'" value="DOWNLOAD">
                            Augmented Artifact
                            <n-tooltip trigger="hover">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px; vertical-align: middle;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                Download artifact in CycloneDX 1.6 format, augmented and enriched by ReARM.
                            </n-tooltip>
                        </n-radio-button>
                        <n-radio-button value="RAW_DOWNLOAD">
                            Raw Artifact
                            <n-tooltip trigger="hover">
                                <template #trigger>
                                    <n-icon size="16" style="margin-left: 4px; vertical-align: middle;">
                                        <QuestionCircle20Regular />
                                    </n-icon>
                                </template>
                                Download artifact exactly as uploaded to ReARM.
                            </n-tooltip>
                        </n-radio-button>
                    </n-radio-group>
                </n-form-item>
                <n-form-item label="Previous Versions">
                    <n-select
                      v-if="artifactVersionHistory.length > 0"
                      style="width: 100%;"
                      v-model:value="selectedVersionForDownload"
                      :options="artifactVersionOptions"
                      placeholder="Select previous version to download (optional)"
                      clearable
                    />
                    <div v-else style="color: #aaa;">No previous versions found.</div>
                </n-form-item>
                <n-button type="success" @click="executeDownload">
                    Download
                </n-button>
            </n-modal>
            <n-modal
                v-model:show="showSbomScoreModal"
                :title="`SBOM score: ${sbomScoreArtifact?.displayIdentifier || sbomScoreArtifact?.uuid || ''}`"
                preset="dialog"
                style="width: 90%; max-width: 1100px"
                :show-icon="false" >
                <div style="color: #999; font-size: 12px; margin-bottom: 8px;">Scored: augmented document, latest version</div>
                <sbom-score-panel
                    v-if="showSbomScoreModal && sbomScoreArtifact"
                    :key="sbomScoreArtifactRun"
                    v-model:pending="sbomArtifactScorePending"
                    :load="loadArtifactSbomScore"
                    file-kind="artifact"
                    :file-id="sbomScoreArtifact.uuid" />
            </n-modal>
            <n-modal
                v-model:show="showScanStatusModal"
                :title="`Scan status: ${scanStatusArtifact?.displayIdentifier || scanStatusArtifact?.uuid || ''}`"
                preset="dialog"
                style="width: 90%; max-width: 1100px"
                :show-icon="false" >
                <div data-testid="artifact-scan-status-modal">
                    <artifact-scan-status-panel
                        v-if="showScanStatusModal && scanStatusArtifact"
                        :key="scanStatusRun"
                        :artifact-uuid="scanStatusArtifact.uuid"
                        :load="loadScanStatusOf"
                        :requeue="isWritable ? requeueScanFanOutOf : undefined"
                        :notify="notify" />
                </div>
            </n-modal>
            <div v-if="release && release.componentDetails">
                <n-grid :cols="7" responsive="screen" item-responsive>
                    <n-gi span="7 s:4">
                        <h3 style="color: #537985; display: inline;">                  
                            <router-link
                                style="text-decoration: none; color: rgb(39 179 223);"
                                :to="{name: isComponent ? 'ComponentsOfOrg' : 'ProductsOfOrg', params: { orguuid: release.orgDetails.uuid, compuuid: release.componentDetails.uuid } }">{{
                                release.componentDetails.name }} </router-link>
                            <span style="margin-left: 6px;">-</span>
                            <router-link
                                v-if="release.branchDetails"
                                style="text-decoration: none; color: rgb(39 179 223); margin-left: 6px;"
                                :to="{ name: isComponent ? 'ComponentsOfOrg' : 'ProductsOfOrg', params: { orguuid: release.orgDetails.uuid, compuuid: release.componentDetails.uuid, branchuuid: release.branchDetails.uuid } }">
                                {{ release.branchDetails.name }}
                            </router-link>
                            <span style="margin-left: 6px;">-</span>
                            <span style="margin-left: 6px;">{{words.componentFirstUpper}} Release
                            <span>-</span>
                            {{ updatedRelease ? updatedRelease.version : '' }}</span>
                        </h3>
                        <n-tooltip v-if="release.previousRelease" trigger="hover">
                            <template #trigger>
                                <Icon class="clickable" style="margin-left:10px; vertical-align: middle;" size="22" @click="goToRelease(release.previousRelease.uuid)"><ChevronLeft20Regular/></Icon>
                            </template>
                            <div><strong>Previous release on this {{ words.branch }}</strong></div>
                            <div>{{ release.previousRelease.version }}</div>
                            <div>Lifecycle: {{ lifecycleLabel(release.previousRelease.lifecycle) }}</div>
                            <div v-if="release.previousRelease.createdDate">Created: {{ commonFunctions.dateDisplay(release.previousRelease.createdDate) }}</div>
                        </n-tooltip>
                        <n-tooltip v-if="release.nextRelease" trigger="hover">
                            <template #trigger>
                                <Icon class="clickable" style="margin-left:4px; vertical-align: middle;" size="22" @click="goToRelease(release.nextRelease.uuid)"><ChevronRight20Regular/></Icon>
                            </template>
                            <div><strong>Next release on this {{ words.branch }}</strong></div>
                            <div>{{ release.nextRelease.version }}</div>
                            <div>Lifecycle: {{ lifecycleLabel(release.nextRelease.lifecycle) }}</div>
                            <div v-if="release.nextRelease.createdDate">Created: {{ commonFunctions.dateDisplay(release.nextRelease.createdDate) }}</div>
                        </n-tooltip>
                        <n-tooltip trigger="hover">
                            <template #trigger>
                                <Icon class="clickable" style="margin-left:10px;" size="16"><Info20Regular/></Icon>
                            </template>
                            <strong>UUID: </strong> {{ releaseUuid }} 
                            <Icon class="clickable" style="margin-left: 5px;" size="14" @click="copyToClipboard(releaseUuid)"><Copy20Regular/></Icon> 
                            <div v-if="updatedRelease.identifiers && updatedRelease.identifiers.length > 0">
                                <strong>Identifiers:</strong>
                                <div v-for="identifier in updatedRelease.identifiers" :key="identifier.idType + identifier.idValue" style="margin-left: 20px;">
                                    <strong>{{ identifier.idType }}:</strong> {{ identifier.idValue }}
                                </div>
                            </div>
                            <div v-if="updatedRelease.preferredBomIdentifier && updatedRelease.preferredBomIdentifier !== releaseUuid">
                                <strong>Preferred BOM identifier:</strong>
                                {{ updatedRelease.preferredBomIdentifier }}
                                <span class="text-muted" style="margin-left: 6px; font-size: 0.85em;">
                                    (used as the BOM root in VDR / OBOM / aggregated SBOM)
                                </span>
                            </div>
                            <div v-if="updatedRelease.sidComponentName">
                                <strong>sid component snapshot:</strong>
                                {{ updatedRelease.sidComponentName }}
                                <span class="text-muted" style="margin-left: 6px; font-size: 0.85em;">
                                    (component name at sid emission time — immutable)
                                </span>
                            </div>
                            <div><strong>Marketing Version: </strong>{{ updatedRelease && updatedRelease.marketingVersion ? updatedRelease.marketingVersion : 'Not Set' }}</div>
                            <div class=""><strong>Organization:</strong> {{ release.orgDetails.name }}</div>
                            <div class="" v-if="updatedRelease.endpoint">
                                <strong>Test endpoint: </strong>
                                <a :href="updatedRelease.endpoint">{{ updatedRelease.endpoint }}</a>
                            </div>
                            <div>
                                <strong>{{ words.branchFirstUpper }}: </strong>
                                <router-link
                                    style="color: white;"
                                    :to="{ name: isComponent ? 'ComponentsOfOrg' : 'ProductsOfOrg', params: { orguuid: release.orgDetails.uuid, compuuid: release.componentDetails.uuid, branchuuid: release.branchDetails.uuid } }">
                                    {{ release.branchDetails.name }}
                                </router-link>
                            </div>
                            <div><strong>Created: </strong>{{ updatedRelease ? (new
                                Date(updatedRelease.createdDate)).toLocaleString('en-CA') : '' }}
                            </div>
                            <div v-if="release.componentDetails.type === 'COMPONENT' && pullRequest !== null && pullRequest.number">
                                <strong>
                                    <span>Pull Request</span>:
                                </strong>
                                <router-link
                                    :to="{ name: 'ComponentsOfOrg', params: { orguuid: release.orgDetails.uuid, compuuid: release.componentDetails.uuid, branchuuid: release.branchDetails.uuid, prnumber: pullRequest.number } }">
                                    #{{ pullRequest.number }} {{ pullRequest.title }}
                                </router-link>
                                <a :href="pullRequest.endpoint">
                                    <Icon class="clickable" size="25" title="Permanent Link"><Link/></Icon>
                                </a>
                            </div>
                        </n-tooltip>
                        <Icon v-if="updatedRelease.lifecycle === 'DRAFT' && isWritable" @click="openEditIdentifiersModal" class="clickable" style="margin-left:10px;" size="16" title="Edit Release Identifiers"><Edit24Regular/></Icon>
                        <router-link :to="{ name: 'ReleaseView', params: { uuid: releaseUuid } }">
                            <Icon class="clickable" style="margin-left:10px;" size="16" title="Permanent Link"><Link/></Icon>
                        </router-link>
                        <n-icon v-if="isWritable && release.componentDetails.type === 'PRODUCT'"
                            size="16"
                            class="clickable icons versionIcon"
                            :title="'Create ' + words.branchFirstUpper + ' From Release'"
                            @click="cloneReleaseToFs(releaseUuid, release.version)"
                            style="margin-left:10px;"
                        ><Copy /></n-icon>
                        <Icon @click="openExportModal" class="clickable" style="margin-left:10px;" size="16" title="Export Release xBOM" ><Download/></Icon>
                        <!-- TEA-5: publish, re-publish and hide on TEA; only where the backend serves TEA. -->
                        <span v-if="teaActing" data-testid="tea-acting" style="margin-left:10px; display: inline-flex; align-items: center; gap: 6px; vertical-align: middle;">
                            <n-spin size="small" /><span class="text-muted">{{ teaActLabel(teaActing) }}</span>
                        </span>
                        <template v-if="teaView && !isDocumentRound && !teaActing">
                            <Icon v-if="!teaView.publication && (teaView.canPublish || teaView.refusal)"
                                data-testid="tea-publish"
                                :class="teaView.canPublish ? 'clickable' : ''"
                                :style="{ marginLeft: '10px', opacity: teaView.canPublish ? 1 : 0.4, cursor: teaView.canPublish ? 'pointer' : 'not-allowed' }"
                                size="16"
                                :title="teaView.canPublish ? 'Publish on TEA' : (teaView.refusalMessage || 'Publish on TEA')"
                                @click="teaView.canPublish && publishOnTea()"><WorldUpload/></Icon>
                            <template v-if="teaView.publication">
                                <span data-testid="tea-badge"
                                    class="clickable"
                                    :title="teaView.publication.state === 'PUBLISHED' ? 'Published on TEA (' + teaView.publication.exposure + ')' : 'Hidden from TEA'"
                                    :style="{ display: 'inline-block', marginLeft: '10px', padding: '2px 10px', borderRadius: '12px', color: 'white', fontSize: '0.8em', whiteSpace: 'nowrap', verticalAlign: 'middle', cursor: 'pointer', background: teaView.publication.state === 'PUBLISHED' && teaView.publication.exposure === 'PUBLIC' ? '#d03050' : teaView.publication.state === 'PUBLISHED' ? '#537985' : '#999' }"
                                    @click="openTeaTab">{{ teaView.publication.state === 'PUBLISHED' ? 'TEA v' + teaView.publication.latestVersion : 'TEA hidden' }}</span>
                                <Icon data-testid="tea-republish" class="clickable" style="margin-left:10px;" size="16" title="Re-publish on TEA (a new version only if anything changed)" @click="republishOnTea"><WorldUpload/></Icon>
                                <Icon v-if="teaView.publication.state === 'PUBLISHED'" data-testid="tea-hide" class="clickable" style="margin-left:10px;" size="16" title="Hide from TEA" @click="hideOnTea"><EyeOff/></Icon>
                            </template>
                        </template>
                    </n-gi>
                    <n-gi v-if="!isDocumentRound" span="7 s:2">
                        <span
                            v-if="showsScanBadge(releaseScanStatus)"
                            :title="releaseScanStatus.title"
                            :style="{ display: 'inline-block', padding: '2px 10px', borderRadius: '12px', color: 'white', fontSize: '0.8em', whiteSpace: 'nowrap', background: scanBadgeBackground(releaseScanStatus) }"
                        >{{ releaseScanStatus.label }}</span>
                        <n-space :size="1" v-else-if="releaseScanStatus.kind === 'ready'">
                            <span title="Criticial Severity Vulnerabilities" class="circle" :style="{background: constants.VulnerabilityColors.CRITICAL, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, 'CRITICAL', ['Vulnerability', 'Weakness'])">{{ updatedRelease.metrics.critical }}</span>
                            <span title="High Severity Vulnerabilities" class="circle" :style="{background: constants.VulnerabilityColors.HIGH, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, 'HIGH', ['Vulnerability', 'Weakness'])">{{ updatedRelease.metrics.high }}</span>
                            <span title="Medium Severity Vulnerabilities" class="circle" :style="{background: constants.VulnerabilityColors.MEDIUM, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, 'MEDIUM', ['Vulnerability', 'Weakness'])">{{ updatedRelease.metrics.medium }}</span>
                            <span title="Low Severity Vulnerabilities" class="circle" :style="{background: constants.VulnerabilityColors.LOW, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, 'LOW', ['Vulnerability', 'Weakness'])">{{ updatedRelease.metrics.low }}</span>
                            <span title="Vulnerabilities with Unassigned Severity" class="circle" :style="{background: constants.VulnerabilityColors.UNASSIGNED, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, 'UNASSIGNED', ['Vulnerability', 'Weakness'])">{{ updatedRelease.metrics.unassigned }}</span>
                            <span v-if="updatedRelease.metrics.kevCount > 0" title="Known exploited vulnerabilities (CISA KEV)" class="circle" :style="{background: constants.KevSeriesColor, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, '', '', { kevOnly: true })">{{ updatedRelease.metrics.kevCount }}</span>
                            <span v-if="cvssPill" :title="cvssPill.title" class="riskPill" :style="{background: cvssPillColor}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, '', '', { sortKey: 'score' })">{{ cvssPill.label }}</span>
                            <span v-if="epssPill" :title="epssPill.title" class="riskPill" :style="{background: constants.EpssPillColor}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, '', '', { sortKey: 'epss' })">{{ epssPill.label }}</span>
                            <div style="width: 30px;"></div>
                            <span title="Licensing Policy Violations" class="circle" :style="{background: constants.ViolationColors.LICENSE, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, '', 'Violation')">{{ updatedRelease.metrics.policyViolationsLicenseTotal }}</span>
                            <span title="Security Policy Violations" class="circle" :style="{background: constants.ViolationColors.SECURITY, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, '', 'Violation')">{{ updatedRelease.metrics.policyViolationsSecurityTotal }}</span>
                            <span title="Operational Policy Violations" class="circle" :style="{background: constants.ViolationColors.OPERATIONAL, cursor: 'pointer'}" @click="viewDetailedVulnerabilitiesForRelease(releaseUuid, '', 'Violation')">{{ updatedRelease.metrics.policyViolationsOperationalTotal }}</span>
                            <Icon
                                v-if="isWritable"
                                class="clickable"
                                size="18"
                                title="Recompute findings from current scan and KEV state (no re-scan)"
                                :style="{ opacity: recomputeFindingsPending ? 0.5 : 1, marginLeft: '10px' }"
                                @click="recomputeFindings">
                                <Refresh/>
                            </Icon>
                        </n-space>
                    </n-gi>
                    <n-gi span="7 s:1">
                        <span class="lifecycle" style="float: right; margin-right: 80px;">
                            <n-tag
                                v-if="updatedRelease.sbomReconcilePending"
                                type="warning"
                                size="small"
                                round
                                style="margin-right: 8px;"
                                title="SBOM components are scheduled for reconciliation; the every-minute scheduler will rebuild the inventory."
                            >SBOM reconcile pending</n-tag>
                            <span v-if="canUpdateLifecycle">
                                <n-dropdown v-if="updatedRelease.lifecycle" trigger="hover" :options="lifecycleOptions" @select="lifecycleChange">
                                    <n-tag type="success">{{ lifecycleOptions.find(lo => lo.key === updatedRelease.lifecycle)?.label }}</n-tag>
                                </n-dropdown>
                            </span>
                            <span v-if="!canUpdateLifecycle">
                                <n-tag type="success">{{ lifecycleLabel(updatedRelease.lifecycle) }}</n-tag>
                            </span>
                        </span>
                    </n-gi>
                </n-grid>
                <n-alert v-if="teaBanner" data-testid="tea-public-banner" type="error" :closable="false" style="margin: 4px 0;">
                    {{ teaBanner }}
                </n-alert>
                <upstream-ingested-marker v-if="upstreamMarkerAvailable && upstreamMarkerOrg" subject="RELEASE" :org-uuid="upstreamMarkerOrg"
                                          :uuid="releaseUuid" :is-org-admin="isOrgAdmin" @snapshot-artifacts="onSnapshotArtifacts" />
            </div>
        </div>

        <div class="row" v-if="release && release.orgDetails && updatedRelease && updatedRelease.orgDetails">
            <n-tabs ref="pageTabsRef" style="padding-left:0.2%;" type="line" show-scroll-button v-model:value="activeTab" @update:value="onTabPicked" animated v-tabs-a11y>
                <n-tab-pane name="components" tab="Components">
                    <!-- A document round (RD2-24): what the round is, where it sits and what it said, in place of
                         the software panels this page hides for it. -->
                    <div class="container" v-if="isDocumentRound && documentRound" data-testid="document-round">
                        <h3>Document round</h3>
                        <n-descriptions :column="1" bordered size="small" label-placement="left">
                            <n-descriptions-item label="Document">{{ documentRound.specification || '—' }}</n-descriptions-item>
                            <n-descriptions-item label="Round">{{ documentRound.round ?? '—' }}</n-descriptions-item>
                            <!-- A round without a path shows no File row (RD2-24 run 1, T-3). -->
                            <n-descriptions-item v-if="documentRound.path" label="File">
                                <a v-if="documentFileUrl(release)" :href="documentFileUrl(release) ?? undefined"
                                   target="_blank" rel="noopener" data-testid="round-file">{{ documentRound.path }}</a>
                                <code v-else>{{ documentRound.path }}</code>
                            </n-descriptions-item>
                            <n-descriptions-item v-if="documentRound.taskPath" label="Task">
                                <router-link :to="documentRound.taskPath" data-testid="round-task">{{ documentRound.taskLabel }}</router-link>
                                <router-link v-if="documentRound.boardPath" :to="documentRound.boardPath" class="round-gap"
                                             data-testid="round-board">Open board</router-link>
                            </n-descriptions-item>
                            <n-descriptions-item v-if="documentRound.reviewItems" label="Review items">{{ documentRound.reviewItems }}</n-descriptions-item>
                            <n-descriptions-item v-if="documentRound.elementChecks" label="Element checks">
                                <span data-testid="round-element-checks">{{ documentRound.elementChecks.line }}</span>
                                <n-tag v-if="documentRound.elementChecks.verdict" size="small" class="round-gap"
                                       :type="verdictType(documentRound.elementChecks.verdict)">{{ documentRound.elementChecks.verdict }}</n-tag>
                            </n-descriptions-item>
                            <n-descriptions-item v-if="documentRound.elementsCount != null" label="Elements">
                                {{ documentRound.elementsCount }}
                            </n-descriptions-item>
                        </n-descriptions>
                    </div>
                    <div class="container" v-if="updatedRelease.componentDetails && updatedRelease.componentDetails.type === 'PRODUCT'">
                        <h3>Components
                            <Icon v-if="isWritable && isUpdatable"
                                class="clickable addIcon" size="25" 
                                title="Add Component Release"
                                @click="showAddComponentReleaseModal=true">
                                <CirclePlus/>
                            </Icon>
                        </h3>
                        <n-data-table :data="updatedRelease.parentReleases" :columns="parentReleaseTableFields" :row-key="parentReleaseRowKey" />
                    </div>
                    <div class="container" v-if="updatedRelease.type !== 'PLACEHOLDER' && updatedRelease.componentDetails.type !== 'PRODUCT' && !isHardware">
                        <h3>Source Code Entries
                            <Icon v-if="isWritable && isUpdatable" class="clickable addIcon" size="25" title="Update Source Code Entry" @click="showReleaseAddProducesSce=true">
                                <CirclePlus/>
                            </Icon>
                        </h3>
                        <n-data-table :data="commits" :columns="commitTableFields" :row-key="artifactsRowKey" />
                    </div>
                    <!-- A document round shows its block and its signed commit only (RD2-24 architecture-2 §2). -->
                    <div class="container" v-if="failedReleaseCommitsFlattened.length > 0 && !isDocumentRound">
                        <h3>Source Code Entries from Failed/Pending Releases</h3>
                        <n-data-table :data="failedReleaseCommitsFlattened" :columns="failedReleaseCommitTableFields" :row-key="(row) => row.uuid" />
                    </div>
                    <div class="container" v-if="!isDocumentRound">
                        <h3>Artifacts
                            <Icon v-if="isWritable" class="clickable addIcon" size="25" title="Add Artifact" @click="showReleaseAddProducesArtifactModal=true">
                                <CirclePlus/>
                            </Icon>
                        </h3>
                        <n-alert v-if="showBearHold" type="warning" :show-icon="false" data-testid="release-waits-for-bear" style="margin-bottom: 8px;">
                            {{ BEAR_HOLD_MESSAGE }}. {{ BEAR_HOLD_DETAIL }}
                            <router-link v-if="isOrgAdmin" data-testid="release-waits-for-bear-link"
                                :to="{ name: 'OrgSettings', params: { orguuid: updatedRelease.orgDetails?.uuid || updatedRelease.org }, query: { tab: 'integrations' } }">{{ BEAR_HOLD_ADMIN_LINK }}</router-link>
                            <span v-else>{{ BEAR_HOLD_NON_ADMIN }}</span>
                        </n-alert>
                        <n-data-table :data="artifacts" :columns="artifactsTableFields" :row-key="artifactsRowKey" />
                        <div v-if="updatedRelease.componentDetails.type === 'COMPONENT' && !isHardware && !isDocumentRound">
                            <h3>Changes in SBOM Components
                                <Icon v-if="isWritable" 
                                    class="clickable addIcon" 
                                    size="20" 
                                    title="Refresh Changes" 
                                    @click="triggerReleaseCompletionFinalizer"
                                    :style="{ opacity: refreshPending ? 0.5 : 1 }">
                                    <Refresh/>
                                </Icon>
                            </h3>
                            <n-data-table
                                :data="combinedChangelogData"
                                :columns="changelogTableFields"
                                :row-key="changelogRowKey"
                                :pagination="{
                                    pageSize: 7
                                }"
                            />
                        </div>
                    </div>
                    <!-- TEA-4: documents ReARM generated for this release. Read-only: download only. -->
                    <div class="container" v-if="generatedArtifacts.length && !isDocumentRound">
                        <h3>Generated artifacts</h3>
                        <n-data-table :data="generatedArtifacts" :columns="generatedArtifactsTableFields" :row-key="artifactsRowKey" />
                    </div>
                    <div class="container" v-if="updatedRelease.componentDetails.type === 'COMPONENT' && !isDocumentRound">
                        <h3>
                            Produced Deliverables
                            <Icon v-if="isWritable && isUpdatable" class="clickable addIcon" size="25" title="Add Deliverable" @click="showReleaseAddDeliverableModal=true">
                                <CirclePlus/>
                            </Icon>
                        </h3>
                        <n-data-table :data="outboundDeliverables" :columns="deliverableTableFields" :row-key="artifactsRowKey" />
                    </div>
                    <div class="container" v-if="false">
                        <h3>
                            Inbound Deliverables
                        </h3>
                        <n-data-table :data="inboundDeliverables" :columns="deliverableTableFields" :row-key="artifactsRowKey" />
                    </div>
                </n-tab-pane>
                <n-tab-pane v-if="isProductRelease" name="underlyingArtifacts" tab="Underlying Artifacts">
                    <div class="container" v-if="productArtifactsLoading">
                        <n-spin size="large" />
                        <p>Loading underlying artifact details...</p>
                    </div>
                    <div class="container" v-else-if="productArtifactsLoaded">
                        <div v-if="underlyingReleaseArtifacts.length > 0">
                            <h3>Artifacts from Underlying Releases</h3>
                            <n-data-table :data="underlyingReleaseArtifacts" :columns="underlyingArtifactsTableFields" :row-key="artifactsRowKey" :pagination="{ pageSize: 8 }" />
                        </div>
                        <div v-else>
                            <p>No artifacts found in underlying releases.</p>
                        </div>
                    </div>
                    <div class="container" v-else>
                        <p>Open this tab to load underlying artifact details.</p>
                    </div>
                </n-tab-pane>
                <n-tab-pane v-if="myUser && myUser.installationType && myUser.installationType !== 'OSS'" name="approvals" tab="Approvals" data-testid="release-approvals-tab">
                    <div class="container" v-if="updatedRelease.type !== 'PLACEHOLDER'">
                        <div v-if="updatedRelease.componentDetails && updatedRelease.componentDetails.type === 'PRODUCT'" style="margin-bottom: 10px;">
                            <strong>Approved Environments: </strong>
                            <template v-if="!showApprovedEnvOverride">
                                <template v-if="updatedRelease.approvedEnvironments && updatedRelease.approvedEnvironments.length">
                                    <n-tag v-for="env in updatedRelease.approvedEnvironments" :key="env" type="success" style="margin-right: 5px;">{{ env }}</n-tag>
                                </template>
                                <span v-else>No approved environments set for this release.</span>
                                <Icon v-if="isOrgAdmin" class="clickable" size="16" title="OVERRIDE approved environments (admin only)" style="margin-left: 8px; vertical-align: middle;" @click="openApprovedEnvOverride">
                                    <Edit24Regular />
                                </Icon>
                            </template>
                            <template v-else>
                                <div style="margin-top: 5px;">
                                    <n-tag type="warning" style="margin-right: 8px;">OVERRIDE MODE</n-tag>
                                    <n-select
                                        v-model:value="approvedEnvOverrideValues"
                                        multiple
                                        filterable
                                        :options="approvedEnvTypeOptions"
                                        placeholder="Select approved environments"
                                        style="margin-top: 5px; max-width: 600px;"
                                    />
                                    <n-space style="margin-top: 8px;">
                                        <n-button type="success" :loading="approvedEnvOverridePending" :disabled="approvedEnvOverridePending" @click="saveApprovedEnvOverride">
                                            Save Override
                                        </n-button>
                                        <n-button @click="cancelApprovedEnvOverride" :disabled="approvedEnvOverridePending">
                                            Cancel
                                        </n-button>
                                    </n-space>
                                </div>
                            </template>
                        </div>
                        <n-space v-if="approvalEntries.length && (isWritable || canReevaluate)" style="margin-bottom: 10px;">
                            <n-button v-if="isWritable" @click="requestApprovals" :loading="requestApprovalsPending" :disabled="requestApprovalsPending" title="Notify everyone who can still approve this release" data-testid="request-approvals">
                                <template #icon>
                                    <n-icon><Bell /></n-icon>
                                </template>
                                Request Approvals
                            </n-button>
                            <!-- Offered to approvers as well as writers on purpose: an approval can
                                 fire a promotion a guard withholds, and the reason usually clears
                                 somewhere else, so the person who approved needs a way to finish
                                 what they started without holding the lifecycle permission. -->
                            <n-button v-if="canReevaluate" @click="reevaluateTriggers" :loading="reevaluatePending"
                                :disabled="reevaluatePending" data-testid="reevaluate-release"
                                title="Re-run this release's rules. Promotes nothing by itself: guards still apply, and anything that already fired is not fired again.">
                                <template #icon>
                                    <n-icon><Refresh /></n-icon>
                                </template>
                                Re-evaluate
                            </n-button>
                        </n-space>
                        <div v-if="openApprovalRequests.length" style="margin-bottom: 10px;">
                            <strong>Open Approval Requests:</strong>
                            <ul style="margin: 5px 0;">
                                <li v-for="req in openApprovalRequests" :key="req.uuid">
                                    {{ new Date(req.requestedAt).toLocaleString('en-CA') }} — requested by {{ resolveUserById(req.requestedBy) }}
                                    <template v-if="req.approvalEntries && req.approvalEntries.length"> — {{ req.approvalEntries.map(approvalEntryNameById).join(', ') }}</template>
                                </li>
                            </ul>
                        </div>
                        <n-space v-if="approvalEntries.length" align="center" :size="16" style="margin-bottom: 6px; font-size: 12px; color: #888;" data-testid="approval-legend">
                            <span><span class="approval-legend-swatch approval-legend-swatch--approve"><n-icon size="12"><Check /></n-icon></span> Approve</span>
                            <span><span class="approval-legend-swatch approval-legend-swatch--reject"><n-icon size="12"><X /></n-icon></span> Disapprove</span>
                            <span>The filled side is your vote. Click it again to clear; a dashed outline means unsaved.</span>
                        </n-space>
                        <n-data-table :data="releaseApprovalTableData" :columns="releaseApprovalTableFields" :row-key="approvalRowKey" />
                        <n-space v-if="hasApprovalChanges" style="margin-top: 5px;">
                            <n-spin :show="approvalPending" small>
                                <n-button @click="triggerApproval" :disabled="approvalPending" data-testid="save-approvals">
                                    <template #icon>
                                        <n-icon><ClipboardCheck /></n-icon>
                                    </template>
                                    <span v-if="approvalPending">Saving...</span>
                                    <span v-else>Save Approvals</span>
                                </n-button>
                            </n-spin>
                            <n-button type="warning" @click="resetApprovals" data-testid="reset-approvals">
                                <template #icon>
                                    <n-icon><Refresh /></n-icon>
                                </template>
                                Reset Approvals
                            </n-button>
                        </n-space>
                    </div>
                </n-tab-pane>
                <n-tab-pane v-if="!isHardware" name="pullRequests" :tab="`Pull Requests${pullRequests.length ? ' · ' + pullRequests.length : ''}`">
                    <div class="container">
                        <p v-if="!pullRequests.length" class="dim">No pull requests reference any of this release's commits.</p>
                        <n-data-table v-else :data="pullRequests" :columns="pullRequestsTableFields" :row-key="(row) => row.uuid"/>
                    </div>
                </n-tab-pane>
                <n-tab-pane v-if="updatedRelease.componentDetails && updatedRelease.componentDetails.type === 'COMPONENT'" name="partOfProducts" tab="Part of Products">
                    <div class="container" v-if="inProductsLoading">
                        <n-spin size="large" />
                        <p>Loading products that ship this release…</p>
                    </div>
                    <div class="container" v-else-if="inProductsLoaded">
                        <component-branches-table
                            v-if="partOfProductsComponentRows.length"
                            :data="partOfProductsComponentRows"
                            :org-uuid="updatedRelease.org"
                            :feature-set-label="featureSetLabel"
                        />
                        <p v-else>This release isn't part of any product release.</p>
                    </div>
                    <div class="container" v-else>
                        <p>Open this tab to load the list of product releases that include this release.</p>
                    </div>
                </n-tab-pane>
                <n-tab-pane name="references" tab="References" data-testid="release-references-tab">
                    <release-references-panel :release-uuid="releaseUuid" :org-uuid="updatedRelease.orgDetails.uuid" :component="updatedRelease.componentDetails" :writable="isWritable" />
                </n-tab-pane>
                <n-tab-pane name="map" tab="Map" data-testid="release-map-tab">
                    <release-map-panel :release-uuid="releaseUuid" />
                </n-tab-pane>
                <n-tab-pane v-if="false" name="tickets" tab="Tickets">
                    <div class="container">
                        <h3>Tickets</h3>
                        <ul v-if="release.ticketDetails">
                            <li v-for="t in release.ticketDetails" :key="t.uuid">
                                <b> {{t.identifier}}:</b> {{t.summary}}
                                <n-badge v-if="t.status === 'DONE'" variant="success" :value="t.status"></n-badge>
                                <n-badge v-else-if="t.status === 'IN_PROGRESS'" variant="primary" value="In Progress" ></n-badge>
                                <n-badge v-else variant="light" :value="t.status"></n-badge>
                                <a :href="t.uri" target="_blank" rel="noopener noreferrer">
                                    <Icon class="clickable icons" size="15" title="Open External Ticket In New Tab">
                                        <Link/>
                                    </Icon>
                                </a>
                                <p>{{t.content}}</p>
                                
                            </li>
                        </ul>
                    </div>
                </n-tab-pane>
                <n-tab-pane v-if="!isDocumentRound" name="bomComponents" tab="BOM Components">
                    <template #tab>
                        BOM Components
                        <safety-pending-badge v-if="release && release.org" :org-uuid="release.org" :release-uuid="releaseUuid"
                            :refresh-key="safetyRefreshKey" />
                    </template>
                    <n-tabs type="line" v-model:value="bomSubTab" @update:value="handleBomSubTabSwitch" animated v-tabs-a11y>
                        <n-tab-pane name="sbomSub" :tab="`SBOM Components${sbomFilteredTotal ? ' \u00b7 ' + sbomFilteredTotal : ''}`">
                    <div class="container">
                        <!-- Release-scoped disclosure gauge. Rendered ABOVE the list and
                             sourced from sbomComponentSupportCoverage, never from the list's
                             own total -- the two agree for the unfiltered case, which is
                             what makes conflating them tempting and wrong. -->
                        <n-alert
                            v-if="sbomViewMode === 'list' && sbomComponentsLoaded
                                && !sbomCoverageLoading"
                            :type="sbomCoverageDisplay.tone"
                            :show-icon="sbomCoverageDisplay.warn"
                            style="margin-bottom: 10px;">
                            <div style="font-size: 13px;">
                                {{ sbomCoverageDisplay.headline }}
                                <!-- The export state, ALWAYS stated when known, beside the
                                     coverage number rather than inferred from whether a
                                     warning happens to be showing. Decision D3 makes this a
                                     build requirement: with injection defaulting off, a full
                                     coverage figure next to an export carrying nothing is a
                                     lie by omission. UNKNOWN renders as "could not be read",
                                     never as OFF -- that would state a choice nobody made. -->
                                <strong v-if="sbomCoverageDisplay.stateLabel">
                                    &mdash; {{ sbomCoverageDisplay.stateLabel }}
                                </strong>
                            </div>
                            <div v-if="sbomCoverageDisplay.exportNote"
                                style="font-size: 12px; margin-top: 4px;">
                                {{ sbomCoverageDisplay.exportNote }}
                            </div>
                        </n-alert>
                        <n-space style="margin-bottom: 8px;" align="center">
                            <n-input
                                v-if="sbomViewMode === 'list'"
                                v-model:value="sbomSearchQueryInput"
                                @update:value="onSbomSearchInput"
                                placeholder="Search by canonical purl"
                                clearable
                                size="small"
                                style="width: 320px;"
                            />
                            <n-select
                                v-if="sbomViewMode === 'list'"
                                v-model:value="sbomAttestationFilter"
                                @update:value="onSbomFilterChange"
                                size="small"
                                style="width: 260px;"
                                :options="sbomAttestationFilterOptions"
                            />
                            <n-select
                                v-if="sbomViewMode === 'list' && sbomPaging.extended.value"
                                v-model:value="sbomPaging.findingsFilter.value"
                                @update:value="onSbomFilterChange"
                                data-testid="sbom-findings-filter"
                                aria-label="Findings filter"
                                size="small"
                                style="width: 180px;"
                                :options="FINDINGS_FILTER_OPTIONS"
                            />
                            <n-select
                                v-if="sbomViewMode === 'list' && sbomPaging.safetyReadable.value"
                                v-model:value="sbomPaging.safetyFilter.value"
                                @update:value="onSbomFilterChange"
                                data-testid="sbom-safety-filter"
                                aria-label="Safety filter"
                                size="small"
                                style="width: 200px;"
                                :options="SAFETY_FILTER_OPTIONS"
                            />
                            <n-button
                                v-if="sbomViewMode === 'list' && isWritable
                                    && sbomAppliedFilter === 'UNATTESTED' && !sbomPaging.viewFiltersApplied.value"
                                size="small" type="primary" ghost
                                :disabled="!canWriteOrg"
                                :title="canWriteOrg ? '' : ATTEST_ALL_ORG_WRITE_SENTENCE"
                                @click="openBulkAttest()">
                                Attest all shown
                            </n-button>
                            <!-- Under isWritable, not canWriteOrg: its Missing hashes half is
                                 COMPONENT WRITE (F-32). The support half gates itself. -->
                            <n-button
                                v-if="sbomViewMode === 'list' && isWritable && !sbomPaging.viewFiltersApplied.value"
                                size="small" ghost data-testid="bulk-assessment"
                                @click="openBulkAttest()">
                                Bulk assessment
                            </n-button>
                            <div v-if="sbomViewMode === 'list' && isWritable && sbomAppliedFilter === 'UNATTESTED'
                                    && !canWriteOrg && !sbomPaging.viewFiltersApplied.value"
                                data-testid="attest-all-org-write" style="flex-basis: 100%; font-size: 12px;">
                                {{ ATTEST_ALL_ORG_WRITE_SENTENCE }}
                            </div>
                            <div v-if="sbomViewMode === 'list' && isWritable && sbomPaging.viewFiltersApplied.value"
                                data-testid="sbom-bulk-needs-all" style="flex-basis: 100%; font-size: 12px;">
                                {{ BULK_NEEDS_ALL_TEXT }}
                            </div>
                            <div v-if="sbomViewMode === 'list' && sbomPaging.safetyReadable.value
                                    && safetyIncompleteText(sbomPaging.safetyIncompleteReasons.value) !== null"
                                data-testid="sbom-safety-incomplete"
                                style="flex-basis: 100%; font-size: 12px; white-space: normal; overflow-wrap: anywhere;">
                                {{ safetyIncompleteText(sbomPaging.safetyIncompleteReasons.value) }}
                            </div>
                            <n-radio-group v-model:value="sbomViewMode" size="small" @update:value="handleSbomViewModeChange">
                                <n-radio-button value="list" label="List" />
                                <n-radio-button value="tree" label="Tree" />
                                <n-radio-button value="gaps" label="Gaps" />
                            </n-radio-group>
                            <n-button
                                v-if="isWritable && !holdsDocuments(updatedRelease.componentDetails)"
                                size="small"
                                @click="reconcileSbomFromTab"
                                :loading="reconcileSbomPending"
                                :disabled="reconcileSbomPending"
                                title="Schedule a reconcile to rebuild this release's SBOM component inventory.">
                                <template #icon>
                                    <n-icon><Refresh /></n-icon>
                                </template>
                                Reconcile
                            </n-button>
                            <n-button
                                v-if="sbomViewMode === 'tree' && sbomGraphLoaded"
                                size="small"
                                @click="expandAllTreeNodes">
                                Expand all
                            </n-button>
                            <n-button
                                v-if="sbomViewMode === 'tree' && sbomGraphLoaded"
                                size="small"
                                @click="collapseAllTreeNodes">
                                Collapse all
                            </n-button>
                        </n-space>
                        <!-- FDAW-22 3.6 item 3a: the group the list is narrowed to, in every view mode until cleared -->
                        <div v-if="sbomAppliedGapLabel" data-testid="sbom-gap-showing"
                            style="display: flex; align-items: center; gap: 8px; margin-bottom: 8px;">
                            <span>Showing: {{ sbomAppliedGapLabel }}</span>
                            <n-button size="tiny" data-testid="sbom-gap-clear" @click="clearSbomGap">Clear</n-button>
                        </div>
                        <div v-if="sbomViewMode === 'gaps'" data-testid="sbom-gaps-view">
                            <SupportGapEditor v-if="updatedRelease?.uuid" :release-uuid="updatedRelease.uuid"
                                :can-write-org="canWriteOrg" :initial-fact="sbomGapsFact"
                                @show-components="onGapShowComponents" @open-bulk="onGapOpenBulk"
                                @open-rule="onGapOpenRule" />
                        </div>
                        <div v-else-if="sbomComponentsLoading && !sbomComponentsLoaded">
                            <n-spin size="medium" />
                            <p>Loading SBOM components...</p>
                        </div>
                        <!-- Scoped to the LIST view. A filtered-empty result used to sit
                             ahead of the tree branch in this chain and swallow it, and the
                             search and filter controls are list-only, so the operator was
                             left staring at "no components match" with nothing on screen
                             able to clear the filter. -->
                        <div v-else-if="sbomComponentsLoaded && sbomComponents.length === 0
                            && sbomViewMode === 'list'">
                            <!-- "the filter matched nothing" and "the release has no
                                 components" are different facts, and the second one is a
                                 claim about the SBOM. Saying it while a filter is active
                                 would report an empty inventory for a release that has one. -->
                            <p v-if="sbomFilterIsActive">
                                No components match this filter.
                                <!-- FDAW-22: under a gap an empty page means the group emptied, not that every
                                     component is disclosed -->
                                <template v-if="sbomAppliedGap">{{ GAP_EMPTY_LIST_TEXT }}</template>
                                <template v-else-if="sbomAppliedFilter === 'UNATTESTED' && !sbomPaging.viewFiltersApplied.value">
                                    Every component in this release has a support disclosure.
                                </template>
                            </p>
                            <p v-else>No SBOM components recorded for this release.</p>
                        </div>
                        <div v-else-if="sbomComponentsLoaded && sbomViewMode === 'list'">
                            <n-data-table
                                :data="sbomComponents"
                                :columns="sbomComponentsTableFields"
                                :row-key="(row: any) => row.uuid"
                            />
                            <n-space align="center" style="margin-top: 8px;">
                                <span style="font-size: 12px; color: #999;">
                                    Showing {{ sbomComponents.length }} of {{ sbomFilteredTotal }}
                                    <template v-if="sbomFilterIsActive">matching</template>
                                    <template v-else>components</template>
                                </span>
                                <n-button
                                    v-if="sbomHasMore"
                                    size="small"
                                    @click="loadMoreSbomComponents"
                                    :loading="sbomPageLoading"
                                    :disabled="sbomPageLoading">
                                    Load more
                                </n-button>
                            </n-space>
                        </div>
                        <div v-else-if="sbomComponentsLoaded && sbomViewMode === 'tree'">
                            <div v-if="sbomGraphLoading && !sbomGraphLoaded">
                                <n-spin size="medium" />
                                <p>Loading dependency graph (one full graph load per session)...</p>
                            </div>
                            <div v-else-if="sbomGraphLoaded && sbomTreeRoots.length === 0">
                                <p>No root components found for this release.</p>
                            </div>
                            <div v-else-if="sbomGraphLoaded" class="sbom-tree-container">
                                <SbomTreeView />
                            </div>
                        </div>
                        <div v-else>
                            <p>Open this tab to load SBOM components.</p>
                        </div>
                        <!-- Software components without an identifier (FDAW-15 3.6, FDAW-98): the keyless nodes of the
                             release's merged SBOM. For a reader it lists and offers no action; the
                             actions are disabled with the sentence without organization write.
                             Text bindings only: every value comes from the SBOM and the server. -->
                        <n-collapse v-if="vendoredLoaded || vendoredError" style="margin-top: 12px;"
                            v-model:expanded-names="vendoredExpanded" data-testid="unidentified-components">
                            <n-collapse-item :title="vendoredPanelTitle(vendoredRows)" name="unidentified">
                                <n-alert v-if="vendoredError" type="error" :show-icon="false" style="font-size: 12px;">
                                    {{ vendoredError }}</n-alert>
                                <n-alert v-if="isWritable && !canWriteOrg && vendoredRows.length" type="info"
                                    :show-icon="true" style="margin-bottom: 8px; font-size: 12px;"
                                    data-testid="unidentified-org-write">
                                    {{ VENDORED_ORG_WRITE_SENTENCE }}
                                </n-alert>
                                <p v-if="!vendoredError && !vendoredRows.length" style="font-size: 12px;"
                                    data-testid="unidentified-empty">{{ VENDORED_EMPTY_TEXT }}</p>
                                <table v-else-if="vendoredRows.length" style="width: 100%; font-size: 12px;">
                                    <tr v-for="{ v, actions } in vendoredRowsView" :key="(v.group || '') + '/' + v.name + '@' + (v.version ?? '')"
                                        data-testid="unidentified-row">
                                        <td>{{ v.group ? v.group + ':' : '' }}{{ v.name }}</td>
                                        <td>{{ v.version }}</td>
                                        <td><n-tag size="small" data-testid="vendored-state">{{ vendoredStateTag(v) }}</n-tag></td>
                                        <td style="word-break: break-all;">{{ v.described ? v.key : '' }}</td>
                                        <td>
                                            <n-space size="small" align="center">
                                                <n-button v-if="actions.describe.shown"
                                                    size="small" data-testid="vendored-describe"
                                                    :disabled="actions.describe.disabled"
                                                    @click="openVendoredDescribe(v)">Describe</n-button>
                                                <span v-if="actions.refusal"
                                                    data-testid="vendored-refusal" style="color: #999;">
                                                    {{ actions.refusal }}</span>
                                                <n-button v-if="actions.attest.shown"
                                                    size="small" type="primary" ghost data-testid="vendored-attest"
                                                    :disabled="actions.attest.disabled"
                                                    @click="openVendoredAttestForm(v)">Attest</n-button>
                                                <n-button v-if="actions.remove.shown"
                                                    size="small" type="error" ghost data-testid="vendored-remove"
                                                    :disabled="actions.remove.disabled"
                                                    @click="openVendoredRemove(v)">Remove description</n-button>
                                            </n-space>
                                        </td>
                                    </tr>
                                </table>
                                <p v-if="vendoredNoSbomNote(vendoredRows, updatedRelease.componentDetails?.type)"
                                    style="font-size: 12px; color: #999;" data-testid="unidentified-no-sbom-note">
                                    {{ VENDORED_NO_SBOM_NOTE }}</p>
                            </n-collapse-item>
                        </n-collapse>
                    </div>
                        </n-tab-pane>
                        <n-tab-pane name="hbomSub" :tab="`HBOM Components${hbomComponents.length ? ' · ' + hbomComponents.length : ''}`">
                            <n-space style="margin-bottom: 8px;" align="center">
                                <n-input v-if="hbomViewMode === 'list'" v-model:value="hbomFilter" placeholder="Filter by name / part number / manufacturer / board location" clearable size="small" style="width: 480px;" />
                                <n-radio-group v-model:value="hbomViewMode" size="small" @update:value="handleHbomViewModeChange">
                                    <n-radio-button value="list" label="List" />
                                    <n-radio-button value="tree" label="Tree" />
                                </n-radio-group>
                                <n-button v-if="hbomViewMode === 'tree'" size="small" @click="expandAllHbomNodes">Expand all</n-button>
                                <n-button v-if="hbomViewMode === 'tree'" size="small" @click="collapseAllHbomNodes">Collapse all</n-button>
                            </n-space>
                            <n-data-table v-if="hbomViewMode === 'list'" :columns="hbomColumns" :data="hbomTableData" :row-key="(r: any) => r.uuid" :pagination="{ pageSize: 25 }" size="small" />
                            <div v-else-if="hbomTreeRoots.length === 0"><p>No hardware tree to display.</p></div>
                            <div v-else class="sbom-tree-container"><HbomTreeView /></div>
                        </n-tab-pane>
                        <n-tab-pane name="vexSub" tab="VEX">
                            <n-space vertical>
                                <div v-if="canImportReleaseVex">
                                    <n-button size="small" type="primary" data-testid="release-import-vex"
                                        @click="showImportReleaseVexModal = true">Import VEX...</n-button>
                                </div>
                                <h3>VEX Statement Proposals for this Release</h3>
                                <n-text depth="3" style="font-size: 12px;">
                                    Showing the latest accept per (scope, finding, component). Earlier accepts collapse into the row's audit trail — click ▶ to expand.
                                </n-text>
                                <n-data-table
                                    :columns="releaseVexColumns"
                                    :data="releaseVexGrouped"
                                    :loading="releaseVexLoading"
                                    :row-key="(row: any) => row.uuid"
                                    :pagination="{ pageSize: 25 }"
                                />
                            </n-space>
                        </n-tab-pane>
                        <n-tab-pane name="safetySub" tab="Safety Context" data-testid="release-safety-context-tab">
                            <release-safety-context v-if="release && release.org" :org-uuid="release.org" :release-uuid="releaseUuid"
                                @changed="safetyRefreshKey++" />
                        </n-tab-pane>
                    </n-tabs>
                </n-tab-pane>
                <n-tab-pane name="compare" tab="Compare">
                    <div class="container">
                        <n-select style="width:50%;" placeholder="Select a version to compare" label="label" :options="releasesOptions" filterable @update:value="getComparison" />
                        <div v-if="selectedReleaseId">
                            <div>
                                <strong>Git Diff Command: </strong>
                                <span v-if="gitdiff !== ''">
                                    <code>{{ gitdiff }}  </code>
                                    <Icon class="clickable icons" title="Copy to clipboard" size="17" @click="copyToClipboard(gitdiff)">
                                        <ClipboardCheck/>
                                    </Icon>
                                </span>
                                <span v-else>
                                    Current Release has no commits to compare with
                                </span>
                            </div>
                            <div>
                                <changelog-view 
                                    :release1prop="selectedReleaseId"
                                    :release2prop="updatedRelease.uuid"
                                    :orgprop="updatedRelease.orgDetails.uuid"
                                    :componenttypeprop="release.componentDetails.type" 
                                    :iscomponentchangelog="false"
                                />
                            </div>
                        </div>
                    </div>
                </n-tab-pane>
                <n-tab-pane name="history" tab="History">
                    <h3>Release History</h3>
                    <n-data-table :columns="releaseHistoryFields" :data="combinedHistoryEvents" class="table-hover" />
                    <h3>Approval History</h3>
                    <n-data-table :columns="approvalHistoryFields" :data="approvalHistoryEvents" class="table-hover" />
                </n-tab-pane>
                <!-- FDAW-197 3.6: the fda check of the release SBOM as published, read-only; no edition gate (D-4). Mounted once
                     when first shown (show:lazy): a return to the tab neither re-runs the check nor drops the profile. -->
                <n-tab-pane v-if="!isDocumentRound" name="fdaCheck" tab="FDA check" display-directive="show:lazy" data-testid="release-fda-check-tab">
                    <ReleaseFdaCheckPanel v-if="updatedRelease && updatedRelease.uuid" :release-uuid="updatedRelease.uuid" />
                </n-tab-pane>
                <!-- SUPPORT: everything this release ASSERTS about support, in one place.
                     Until now these controls were scattered down the Components tab, between
                     the component table and the artifact list, where an operator preparing a
                     submission had to know they were there. Components is the inventory of
                     what this release IS; this tab is what we CLAIM about it, and the two
                     were only ever adjacent by accident.

                     PRODUCT-gated as a whole. The assessment narrative of any release, a
                     component's included, is set at submission time: Create and Resubmit in the
                     Regulatory tab ask for it (the organization default or one for this release)
                     and write the same override this tab edits. A component release's disclosure
                     gauge already sits above the SBOM list where the attesting happens, so a tab
                     here would carry one number and nothing to do with it.

                     ATTESTATION EDITING IS DELIBERATELY NOT HERE. "Attest all shown", the
                     per-row action and the bulk sweep stay in BOM Components > SBOM, beside
                     the list they act on: a control that writes a regulatory claim across
                     five thousand components belongs next to the rows it will write, not next
                     to a summary of them. This tab reports the number and links to them. -->
                <n-tab-pane v-if="isProductRelease" name="support" tab="Support">
                    <!-- The per-release assessment narrative OVERRIDE. The org default is
                         shown read-only underneath so the author can see what they are
                         replacing: without it, "override" is an instruction to write
                         something without being told what it displaces.

                         The PRODUCT gate is on the TAB, not here. It used to be on this div,
                         next to an identical one on the device-window block and a third on
                         the assessment block -- three copies of one fact, which is how they
                         come to disagree. -->
                    <div class="container">
                        <h3>Cover summary for this release</h3>
                        <p class="text-muted" style="max-width: 760px;">
                            Overrides the organization default below, for this release only.
                            Leave it empty to inherit. Clearing a saved override returns this
                            release to the default &mdash; it does not remove the
                            cover summary from the generated documents.
                        </p>
                        <n-input v-model:value="releaseNarrative" type="textarea" :rows="5"
                            style="max-width: 760px;"
                            :maxlength="FDA_PROSE_MAX_LENGTH" show-count
                            :disabled="!isWritable || savingReleaseNarrative"
                            @update:value="releaseNarrativeError = null"
                            placeholder="Leave empty to use the organization default." />
                        <div style="margin-top: 8px;">
                            <n-button v-if="isWritable" size="small" type="primary"
                                :disabled="!releaseNarrativeDirty" :loading="savingReleaseNarrative"
                                @click="saveReleaseNarrative">Save cover summary</n-button>
                            <span v-if="!releaseNarrativeIsOverridden" class="text-muted"
                                style="font-size: 12px; margin-left: 10px;">
                                This release currently inherits the organization default.
                            </span>
                        </div>
                        <n-alert v-if="releaseNarrativeError" type="error" :show-icon="true"
                            style="font-size: 12px; max-width: 720px; margin-top: 10px;">
                            {{ releaseNarrativeError }}
                        </n-alert>
                        <div style="margin-top: 14px;">
                            <div class="text-muted" style="font-size: 12px;">
                                Organization default (read-only, edited in Organization Settings)
                            </div>
                            <n-input v-if="orgNarrativeDefault" type="textarea" :rows="3"
                                style="max-width: 760px;" readonly :value="orgNarrativeDefault" />
                            <span v-else class="text-muted" style="font-size: 12px;">
                                No organization default has been authored yet. With no override
                                here either, a package that requires a cover summary cannot be built.
                            </span>
                        </div>
                    </div>
                    <div class="container">
                        <h3>Disclosure coverage</h3>
                        <!-- THE SAME GAUGE AS THE ONE ABOVE THE SBOM LIST, from the same
                             release-scoped source, and deliberately duplicated rather than
                             moved. The copy above the list is what guides the attesting -- it
                             is the number that moves as the operator works -- and removing it
                             would leave that screen with no answer to "am I done yet". This
                             copy is the one a submission author reads. Both render
                             sbomCoverageDisplay, so they cannot disagree. -->
                        <n-spin v-if="sbomCoverageLoading" size="small" />
                        <n-alert v-else
                            :type="sbomCoverageDisplay.tone"
                            :show-icon="sbomCoverageDisplay.warn"
                            style="margin-bottom: 10px; max-width: 720px;">
                            <div style="font-size: 13px;">
                                {{ sbomCoverageDisplay.headline }}
                                <strong v-if="sbomCoverageDisplay.stateLabel">
                                    &mdash; {{ sbomCoverageDisplay.stateLabel }}
                                </strong>
                            </div>
                            <div v-if="sbomCoverageDisplay.exportNote"
                                style="font-size: 12px; margin-top: 4px;">
                                {{ sbomCoverageDisplay.exportNote }}
                            </div>
                        </n-alert>
                        <n-button size="small" type="primary" ghost @click="goToSbomComponents">
                            Attest components in BOM Components
                        </n-button>
                    </div>
                </n-tab-pane>
                <!-- TEA-5: the release's publication on TEA, its own tab where the release's profile has
                     publishing switched on. Read-only: the actions sit in the header. -->
                <n-tab-pane v-if="teaTabShown" name="tea" tab="TEA" data-testid="release-tea-tab">
                    <div class="container" v-if="teaView.publication" data-testid="tea-section">
                        <h3>Transparency Exchange (TEA)</h3>
                        <div style="margin-bottom: 8px;">
                            <div><strong>State: </strong>{{ teaView.publication.state }} ({{ teaView.publication.exposure }})</div>
                            <div v-if="teaView.publication.state === 'HIDDEN'" data-testid="tea-hidden"><strong>Hidden from TEA:</strong> TEA readers no longer see this release.</div>
                            <div v-if="teaConcealedLine" data-testid="tea-concealed">{{ teaConcealedLine }}</div>
                            <div v-if="teaNoAggregateLine" data-testid="tea-no-aggregate">{{ teaNoAggregateLine }}</div>
                            <div><strong>TEA release id: </strong>{{ teaView.publication.uuid }}
                                <Icon class="clickable" style="margin-left: 5px;" size="14" title="Copy" @click="copyToClipboard(teaView.publication.uuid)"><Copy20Regular/></Icon>
                            </div>
                            <div><strong>TEA URL: </strong>{{ teaPublicUrlText(teaView) }}
                                <Icon v-if="teaView.publication.publicUrl" class="clickable" style="margin-left: 5px;" size="14" title="Copy" @click="copyToClipboard(teaView.publication.publicUrl)"><Copy20Regular/></Icon>
                            </div>
                            <div v-if="teaView.publication.cascadeOf" data-testid="tea-published-with">{{ teaPublishedWithText(teaView.publication) }}</div>
                            <div v-else><strong>Profile: </strong>{{ teaProfileSourceText }}</div>
                            <div v-if="teaView.publication.tei"><strong>TEI: </strong>{{ teaView.publication.tei }}</div>
                            <div v-if="teaView.publication.lastPublishedDate"><strong>Last published: </strong>{{ new Date(teaView.publication.lastPublishedDate).toLocaleString('en-CA') }}<span v-if="teaView.publication.lastPublishedBy"> by {{ resolveUserById(teaView.publication.lastPublishedBy) }}</span></div>
                            <div v-if="teaView.publication.state === 'HIDDEN' && teaView.publication.lastHiddenDate"><strong>Hidden: </strong>{{ new Date(teaView.publication.lastHiddenDate).toLocaleString('en-CA') }}</div>
                        </div>
                        <n-alert v-if="teaWithdrawnLine" type="warning" :show-icon="false" style="margin-bottom: 8px;" data-testid="tea-withdrawn-notice">{{ teaWithdrawnLine }}</n-alert>
                        <div v-else-if="teaWithdrawn.failed" class="text-muted" style="margin-bottom: 8px;" data-testid="tea-withdrawn-unknown">{{ TEA_WITHDRAWN_UNKNOWN }}</div>
                        <n-data-table :data="teaCollections" :columns="teaCollectionsTableFields" :row-key="teaRowKey" />
                    </div>
                    <div class="container" v-else data-testid="tea-not-published">
                        <h3>Transparency Exchange (TEA)</h3>
                        <p>This release is not published on TEA.</p>
                        <p v-if="!teaView.canPublish && teaView.refusalMessage" data-testid="tea-not-published-reason" class="text-muted">{{ teaView.refusalMessage }}</p>
                        <p v-else-if="teaView.canPublish" data-testid="tea-not-published-hint" class="text-muted">Publish it with the publish button beside the release title.</p>
                    </div>
                </n-tab-pane>
                <!-- TEA-30: the release's regulatory submissions (Pro), per kind with every version, its own
                     tab right after TEA: one row per kind the release offers (switched on for its
                     component, or already submitted, so the history keeps the tab). Create and
                     Resubmit of a kind carrying the assessment narrative ask for it first, on any
                     release: the organization default or one written for this release. -->
                <n-tab-pane v-if="regulatoryTabShown" name="regulatory" tab="Regulatory" data-testid="release-regulatory-tab">
                    <div class="container" data-testid="submissions-section">
                        <h3>Regulatory submissions</h3>
                        <ReleaseSubmissionsPanel
                            :org-uuid="updatedRelease?.org"
                            :release-uuid="updatedRelease?.uuid"
                            :release-version="updatedRelease?.version"
                            :lifecycle="updatedRelease?.lifecycle"
                            :component-uuid="updatedRelease?.componentDetails?.uuid"
                            :component-name="updatedRelease?.componentDetails?.name"
                            :kinds="regulatoryPackageKinds"
                            :is-writable="isWritable"
                            :can-write-org="canWriteOrg"
                            :can-write-finding-analysis="canWriteFindingAnalysisHere"
                            :installation-type="myUser?.installationType"
                            :current-user="myUser?.uuid"
                            :names="teaPerspectiveNames()"
                            :component-type="updatedRelease?.componentDetails?.type"
                            :narrative-override="releaseNarrativeBaseline"
                            :org-narrative="orgNarrativeDefault"
                            :tea-view="teaView"
                            :tea-acting="teaActing !== null"
                            :routed="packageRouted"
                            :selected-kind="packageSelectedKind"
                            :selected-version="packageSelectedVersion"
                            @select-version="packageRoute.selectVersion"
                            @narrative-saved="onSubmissionNarrativeSaved"
                            @share="shareWithCustomers"
                            @fix="onReadinessFix"
                            ref="submissionsPanel" />
                        <ConfirmOrgAssessmentsModal
                            v-if="updatedRelease?.uuid"
                            v-model:show="showConfirmOrgAssessments"
                            :release-uuid="updatedRelease.uuid"
                            :component-name="updatedRelease?.componentDetails?.name"
                            :release-version="updatedRelease?.version"
                            @confirmed="onOrgAssessmentsConfirmed" />
                    </div>
                </n-tab-pane>
                <n-tab-pane name="meta" tab="Meta">
                    <div class="container">
                        <div v-if="release?.document">
                            <h3>Document</h3>
                            <!-- This release IS a document version: it points at bytes in a
                                 repository at the commit its source code entry pins, which is why
                                 the commit and repository are not repeated here. -->
                            <n-descriptions :column="1" bordered size="small" label-placement="left">
                                <n-descriptions-item label="Type">
                                    {{ specWord(release.document.specification) || '—' }}
                                </n-descriptions-item>
                                <n-descriptions-item label="Round" v-if="release.document.round">
                                    {{ release.document.round }}
                                </n-descriptions-item>
                                <n-descriptions-item label="File">
                                    <a v-if="documentFileUrl(release)" :href="documentFileUrl(release) ?? undefined"
                                       target="_blank" rel="noopener">{{ release.document.path }}</a>
                                    <code v-else>{{ release.document.path }}</code>
                                </n-descriptions-item>
                                <n-descriptions-item label="Digest">
                                    <code style="font-size: 11px;">{{ release.document.digest }}</code>
                                </n-descriptions-item>
                                <n-descriptions-item label="Verdict" v-if="documentVerdict(release)">
                                    <n-tag size="small" :type="verdictType(documentVerdict(release))">
                                        {{ outcomeWord(documentVerdict(release)) }}
                                    </n-tag>
                                </n-descriptions-item>
                            </n-descriptions>

                            <template v-if="documentReviewItems.length">
                                <h4 class="mt-3">Review items</h4>
                                <n-data-table size="small" :columns="reviewItemColumns" :data="documentReviewItems"
                                              :pagination="false" :bordered="false"/>
                            </template>
                        </div>
                        <div>
                            <h3>Notes</h3>
                            <n-input type="textarea" v-if="isWritable"
                                v-model:value="updatedRelease.notes" rows="2" />
                            <n-input type="textarea" v-else :value="updatedRelease.notes" rows="2" readonly />
                            <n-button v-if="isWritable" @click="save"
                                v-show="release.notes !== updatedRelease.notes">Save Notes</n-button>
                        </div>
                        <!-- The RELEASE's own lifecycle dates. Metadata about this
                             version, which is what this tab is for, and deliberately NOT a
                             device window: these feed TEA and CLE.

                             Here rather than on Components since 2026-09-21. On Components
                             they sat under a read-only DEVICE support window, and the two
                             headings a few pixels apart were read as one control often
                             enough that the explainer had to open by saying they were not.
                             The device window is declared on the product component and shown
                             per shipment on Distribution; this release-level pair is
                             metadata, so it lives with the metadata. -->
                        <div>
                            <h3 class="mt-3">Release lifecycle dates</h3>
                            <n-alert type="default" :show-icon="false" style="font-size: 12px; margin-bottom: 10px; max-width: 720px;">
                                When this <strong>version</strong> stops being supported and sold.
                                Each date becomes a CLE lifecycle event for this release &mdash;
                                <code>END_OF_SUPPORT</code> and <code>END_OF_LIFE</code> &mdash;
                                served through the TEA endpoint and the CLE export, so a downstream
                                consumer tracking your versions learns when this one lapses.
                                <span style="display:block; margin-top:6px;">
                                    Separate from the <strong>device support window</strong>,
                                    which is the section 524B commitment about the hardware and is
                                    declared on the product component, not here. A device outlives
                                    many versions, so the two dates differ on purpose.
                                </span>
                            </n-alert>
                            <n-space align="end" style="margin-bottom: 8px;">
                                <div>
                                    <div class="text-muted" style="font-size: 12px;">Release end of support</div>
                                    <n-date-picker v-model:formatted-value="deviceWindow.eos"
                                        value-format="yyyy-MM-dd" type="date" clearable
                                        @update:formatted-value="deviceWindowError = null"
                                        :disabled="!isWritable || savingDeviceWindow" style="width: 200px;" />
                                </div>
                                <div>
                                    <div class="text-muted" style="font-size: 12px;">Release end of life / end of sale</div>
                                    <n-date-picker v-model:formatted-value="deviceWindow.eol"
                                        value-format="yyyy-MM-dd" type="date" clearable
                                        @update:formatted-value="deviceWindowError = null"
                                        :disabled="!isWritable || savingDeviceWindow" style="width: 200px;" />
                                </div>
                                <n-button v-if="isWritable" size="small" type="primary"
                                    :disabled="!deviceWindowDirty" :loading="savingDeviceWindow"
                                    @click="saveDeviceWindow">Save dates</n-button>
                            </n-space>
                            <n-alert v-if="deviceWindowError" type="error" :show-icon="true"
                                style="font-size: 12px; max-width: 720px; margin-bottom: 10px;">
                                {{ deviceWindowError }}
                            </n-alert>
                        </div>
                        <!-- FDAW-74: the version the device shows its user, written into the release SBOM,
                             the support addendum and the device support statement. Read and written by its
                             own documents (useReleaseDisplayedVersion, reset and fenced on navigation); hidden
                             while not loaded for THIS release and on a server without the field. -->
                        <div v-if="releaseDisplayedVersionLoaded" data-testid="release-displayed-version-block">
                            <h3 class="mt-3">Displayed version</h3>
                            <n-alert type="default" :show-icon="false" style="font-size: 12px; margin-bottom: 10px; max-width: 720px;">
                                {{ DISPLAYED_VERSION_INTRO }}
                            </n-alert>
                            <n-alert v-if="isShippedOrLater(updatedRelease.lifecycle)" type="warning" :show-icon="true"
                                data-testid="release-displayed-version-shipped-note"
                                style="font-size: 12px; margin-bottom: 10px; max-width: 720px;">
                                {{ DISPLAYED_VERSION_SHIPPED_NOTE }}
                            </n-alert>
                            <n-space align="end" style="margin-bottom: 8px;">
                                <n-input v-model:value="releaseDisplayedVersion" :placeholder="DISPLAYED_VERSION_PLACEHOLDER"
                                    :maxlength="DISPLAYED_VERSION_MAX_LENGTH" show-count
                                    :disabled="!isWritable || savingReleaseDisplayedVersion" style="width: 360px;"
                                    data-testid="release-displayed-version-input"
                                    @update:value="releaseDisplayedVersionError = null" />
                                <n-button v-if="isWritable" size="small" type="primary" data-testid="release-displayed-version-save"
                                    :disabled="!releaseDisplayedVersionDirty || savingReleaseDisplayedVersion"
                                    :loading="savingReleaseDisplayedVersion"
                                    @click="saveReleaseDisplayedVersion(false)">{{ DISPLAYED_VERSION_SAVE }}</n-button>
                                <n-button v-if="isWritable && releaseDisplayedVersionIsSet" size="small" data-testid="release-displayed-version-clear"
                                    :disabled="savingReleaseDisplayedVersion"
                                    @click="saveReleaseDisplayedVersion(true)">{{ DISPLAYED_VERSION_CLEAR }}</n-button>
                            </n-space>
                            <div class="text-muted" style="font-size: 12px; max-width: 720px; margin-bottom: 8px;">{{ DISPLAYED_VERSION_HINT }}</div>
                            <n-alert v-if="releaseDisplayedVersionError" type="error" :show-icon="true" data-testid="release-displayed-version-error"
                                style="font-size: 12px; max-width: 720px; margin-bottom: 10px;">
                                {{ releaseDisplayedVersionError }}
                            </n-alert>
                        </div>
                        <!-- SCORE-42: the licence ReARM declares on this release's SBOM node. On the
                             Meta tab because every release has one (the Support tab is product-only).
                             The effective line comes first, so an override shows what it displaces.
                             State and loading live in useReleaseDeclaredLicense (reset and fenced on
                             navigation); hidden while not loaded for THIS release, and the unsupported
                             note only when the server cannot answer (schema drift). -->
                        <div v-if="declaredLicenseSupported && releaseLicenseLoaded" data-testid="release-license-block">
                            <h3 class="mt-3">Declared licence for this release</h3>
                            <n-alert type="default" :show-icon="false" style="font-size: 12px; margin-bottom: 10px; max-width: 720px;">
                                {{ RELEASE_INTRO }}
                            </n-alert>
                            <div data-testid="release-license-effective" style="margin-bottom: 8px;">
                                {{ effectiveLicenseLine(releaseLicenseEffective) }}<template v-if="releaseLicenseEffective?.url">, text at
                                    <a v-if="licenseUrlHref(releaseLicenseEffective.url)" :href="licenseUrlHref(releaseLicenseEffective.url) ?? undefined"
                                        target="_blank" rel="noopener noreferrer">{{ releaseLicenseEffective.url }}</a>
                                    <span v-else>{{ releaseLicenseEffective.url }}</span></template>
                            </div>
                            <div class="text-muted" style="font-size: 12px;">Licence expression for this release</div>
                            <n-space align="end" style="margin-bottom: 8px;">
                                <n-input v-model:value="releaseLicense" :placeholder="RELEASE_PLACEHOLDER"
                                    :disabled="!isWritable || savingReleaseLicense" style="width: 360px;"
                                    data-testid="release-license-override"
                                    @update:value="releaseLicenseError = null" />
                                <n-button v-if="isWritable" size="small" type="primary" data-testid="release-license-save"
                                    :disabled="!releaseLicenseDirty || savingReleaseLicense" :loading="savingReleaseLicense"
                                    @click="saveReleaseLicense(false)">Save licence</n-button>
                                <n-button v-if="isWritable && releaseLicenseIsOverridden" size="small" data-testid="release-license-clear"
                                    :disabled="savingReleaseLicense"
                                    @click="saveReleaseLicense(true)">Clear</n-button>
                            </n-space>
                            <div class="text-muted" style="font-size: 12px; max-width: 720px; margin-bottom: 8px;">{{ EXPRESSION_HINT }}</div>
                            <n-alert v-if="releaseLicenseError" type="error" :show-icon="true" data-testid="release-license-error"
                                style="font-size: 12px; max-width: 720px; margin-bottom: 10px;">
                                {{ releaseLicenseError }}
                            </n-alert>
                        </div>
                        <div v-if="!declaredLicenseSupported" class="text-muted mt-3" data-testid="release-license-unsupported">{{ UNSUPPORTED_NOTE }}</div>
                        <div>
                            <h3 class="mt-3">Tags</h3>
                            <n-data-table :columns="releaseTagsFields" :data="updatedRelease.tags" class="table-hover" />
                            <n-form class="pb-5 mb-5" 
                                v-if="isWritable">
                                <n-input-group>
                                    <n-select class="w-50" v-model:value="newTagKey" placeholder="Input or select tag key"
                                    filterable tag :options="releaseTagKeys" required />
                                    <n-input v-model:value="newTagValue" required placeholder="Enter tag value" />
                                    <n-button attr-type="submit" @click="addTag">Set Tag Entry</n-button>
                                </n-input-group>
                            </n-form>
                        </div>
                    </div>
                    
                </n-tab-pane>
            </n-tabs>
        </div>
        <n-modal
            style="width: 90%;"
            v-model:show="showAddComponentReleaseModal"
            preset="dialog"
            :show-icon="false" >
            <create-release class="addComponentRelease" v-if="updatedRelease.orgDetails"
                :attemptPickRelease="true"
                :orgProp="updatedRelease.orgDetails.uuid"
                @createdRelease="addComponentRelease" />
        </n-modal>

        <n-modal
            style="width: 90%;"
            v-model:show="showReleaseAddProducesSce"
            preset="dialog"
            :show-icon="false">
            <create-source-code-entry v-if="updatedRelease.orgDetails" @updateSce="updateSce"
                :inputOrgUuid="updatedRelease.orgDetails.uuid"
                :inputBranch="updatedRelease.branchDetails.uuid" />
        </n-modal>
        <n-modal
            v-model:show="showReleaseAddProducesArtifactModal"
            style="width: 90%;"
            preset="dialog"
            :show-icon="false" >
            <create-artifact v-if="updatedRelease.orgDetails" @addArtifact="addArtifact"
                :inputOrgUuid="updatedRelease.orgDetails.uuid"
                :inputRelease="updatedRelease.uuid"
                :inputSourceCodeEntry="updatedRelease.sourceCodeEntry"
                :inputBelongsTo="'RELEASE'" />
        </n-modal>
        <n-modal
            v-model:show="showSCEAddArtifactModal"
            style="width: 90%;"
            preset="dialog"
            :show-icon="false" >
            <create-artifact v-if="updatedRelease.orgDetails" @addArtifact="addArtifact"
                :inputOrgUuid="updatedRelease.orgDetails.uuid"
                :inputRelease="updatedRelease.uuid"
                :inputSce="sceAddArtifactSceId"
                :inputBelongsTo="'SCE'" />
        </n-modal>
        <n-modal
            v-model:show="showDeliverableAddArtifactModal"
            style="width: 90%;"
            preset="dialog"
            :show-icon="false" >
            <create-artifact v-if="updatedRelease.orgDetails" @addArtifact="addArtifact"
                :inputOrgUuid="updatedRelease.orgDetails.uuid"
                :inputRelease="updatedRelease.uuid"
                :inputDeliverarble="deliverableAddArtifactSceId"
                :inputBelongsTo="'DELIVERABLE'" />
        </n-modal>
        <n-modal
            v-model:show="showAddNewBomVersionModal"
            style="width: 90%;"
            preset="dialog"
            :show-icon="false" >
            <create-artifact v-if="updatedRelease.orgDetails" @addArtifact="addArtifact"
                :inputOrgUuid="updatedRelease.orgDetails.uuid"
                :inputRelease="updatedRelease.uuid"
                :inputSce="deliverableAddArtifactSceId"
                :inputDeliverarble="deliverableAddArtifactSceId"
                :inputBelongsTo="addNewBomBelongsTo"
                :isUpdateExistingBom="true"
                :updateArtifact="artifactToUpdate"
                />
        </n-modal>
        <n-modal
            v-model:show="showReleaseAddDeliverableModal"
            style="width: 90%;"
            preset="dialog"
            :show-icon="false" >
            <create-deliverable v-if="updatedRelease.orgDetails"
                :inputOrgUuid="updatedRelease.orgDetails.uuid"
                :inputRelease="updatedRelease.uuid"
                :inputBranch="updatedRelease.branch"
                :isHardware="isHardware"
                @addDeliverable="addArtifact"
                />
        </n-modal>
        <n-modal
            v-model:show="cloneReleaseToFsObj.showModal"
            :title="'Create ' + words.branchFirstUpper + ' From Release - ' + cloneReleaseToFsObj.version"
            preset="dialog"
            :show-icon="false" >
            <n-form>
                <n-input
                    v-model:value="cloneReleaseToFsObj.fsName"
                    required
                    :placeholder="'Enter New ' + words.branchFirstUpper + ' Name'" 
                />
                <n-button type="success" @click="createFsFromRelease">Create</n-button>
            </n-form>
        </n-modal>
        <vulnerability-modal
            v-model:show="showDetailedVulnerabilitiesModal"
            :component-name="release.componentDetails?.name || ''"
            :version="updatedRelease.version || ''"
            :artifact-display-id="currentArtifactDisplayId"
            :data="detailedVulnerabilitiesData"
            :loading="loadingVulnerabilities"
            :artifacts="currentReleaseArtifacts"
            :org-uuid="currentReleaseOrgUuid"
            :dtrack-project-uuids="currentDtrackProjectUuids"
            :release-uuid="currentArtifactDisplayId ? '' : releaseUuid"
            :branch-uuid="release.branchDetails?.uuid || ''"
            :branch-name="release.branchDetails?.name || ''"
            :component-uuid="release.componentDetails?.uuid || ''"
            :component-type="release.componentDetails?.type || ''"
            :artifact-view-only="!!currentArtifactDisplayId"
            :initial-severity-filter="currentSeverityFilter"
            :initial-type-filter="currentTypeFilter"
            :initial-kev-only="currentKevOnly"
            :initial-show-suppressed="currentShowSuppressed"
            :initial-finding-keys="currentFindingKeys"
            :initial-finding-keys-truncated="currentFindingKeysTruncated"
            :initial-sort-key="currentSortKey"
            :can-import-vex="canWriteFindingAnalysisHere && isWritable && !currentArtifactDisplayId"
            @refresh-data="handleRefreshVulnerabilityData"
        />
        <import-release-vex-modal
            v-if="releaseUuid"
            v-model:show="showImportReleaseVexModal"
            :org="release.orgDetails?.uuid || ''"
            :release="releaseUuid"
            @applied="onReleaseVexImported"
        />
        <n-modal
            v-model:show="showUploadArtifactModal"
            title='Upload Artifact'
            preset="dialog"
            :show-icon="false" >
            <n-form-item label="Select Artifact: ">
                <n-upload v-model:value="fileList" @change="onFileChange">
                    <n-button>
                    Upload File
                    </n-button>
                </n-upload>
            </n-form-item>
            <n-form-item label="Artifact Tag: ">
                <n-input v-model:value="fileTag" placeholder="Tag for artifact"></n-input>
            </n-form-item>
            <n-button @click="submitForm">Submit</n-button>
        </n-modal>
        <n-modal
            v-model:show="showEditIdentifiersModal"
            title='Edit Release Identifiers'
            preset="dialog"
            style="width: 70%;"
            :show-icon="false">
            <n-form>
                <n-form-item label="Release Identifiers">
                    <n-dynamic-input v-model:value="updatedRelease.identifiers" :on-create="onCreateIdentifier">
                        <template #create-button-default>
                            Add Identifier

                        </template>
                        <template #default="{ value }">
                            <n-select style="width: 200px;" v-model:value="value.idType"
                                :options="[{label: 'PURL', value: 'PURL'}, {label: 'TEI', value: 'TEI'}, {label: 'CPE', value: 'CPE'}]" />
                            <compliance-document-select v-if="value.idType === 'COMPLIANCE_DOCUMENT'" v-model:value="value.idValue" />
                            <n-input v-else type="text" minlength="100" v-model:value="value.idValue" placeholder="Enter identifier value" />
                        </template>
                    </n-dynamic-input>
                </n-form-item>
                <n-space>
                    <n-button type="success" @click="saveIdentifiers">Save Changes</n-button>
                    <n-button @click="cancelIdentifierEdit">Cancel</n-button>
                </n-space>
            </n-form>
        </n-modal>
        <n-modal
            v-model:show="showEditArtifactTagsModal"
            title="Edit Artifact Tags"
            preset="dialog"
            style="width: 60%;"
            :show-icon="false">
            <div v-if="editingArtifactTags">
                <p style="margin-bottom: 8px; color: #999;">System tags are read-only. User-defined tags can be added or removed.</p>
                <n-data-table :columns="artifactTagsFields" :data="groupedArtifactTags" class="table-hover" style="margin-bottom: 12px;" />
                <n-form v-if="isWritable">
                    <n-input-group>
                        <n-input v-model:value="newArtifactTagKey" placeholder="Enter tag key" style="width: 40%;" />
                        <n-input v-model:value="newArtifactTagValue" placeholder="Enter tag value" />
                        <n-button @click="addArtifactTag">Add Tag</n-button>
                    </n-input-group>
                </n-form>
            </div>
        </n-modal>
            </div>
    </div>
        <n-modal
            v-model:show="commitClaimModalOpen"
            title="Claim this commit"
            preset="dialog"
            style="width: 620px;"
            :show-icon="false">
            <n-form label-placement="top">
                <p class="text-muted" v-if="commitClaimSubject">
                    {{ commitClaimSubject.commit }}<span v-if="!commitClaimSubject.recognized && !commitClaimClaims.length">
                    — nobody is accountable for it yet</span>.
                </p>
                <!-- Where everybody stands, and the way out of a contested commit: whoever should
                     not have claimed it withdraws their statement. The log keeps the withdrawal;
                     the standing claims are what recognition is computed from. -->
                <n-alert v-if="commitClaimClaims.length" :type="commitClaimSubject?.attestation?.state === 'CONFLICT' ? 'error' : 'default'"
                    :show-icon="false" style="margin-bottom: 0.9rem; font-size: 13px;">
                    <div v-if="commitClaimSubject?.attestation?.state === 'CONFLICT'" style="margin-bottom: 6px;">
                        Two principals each say this commit is theirs. It stays contested until one
                        of them withdraws.
                    </div>
                    <div v-for="c in commitClaimClaims" :key="c.uuid"
                        style="display: flex; align-items: center; gap: 8px; margin-top: 4px;">
                        <n-tag size="tiny" :type="c.verdict === 'MINE' ? 'success' : 'warning'" :bordered="false">
                            {{ c.verdict === 'MINE' ? 'claims it' : 'disowns it' }}
                        </n-tag>
                        <span>{{ c.actorName || (c.actorType === 'AGENT' ? 'an agent' : 'a user') }}</span>
                        <span class="text-muted" v-if="c.createdDate">{{ new Date(c.createdDate).toLocaleString('en-CA') }}</span>
                        <span class="text-muted" v-if="c.note">— {{ c.note }}</span>
                        <n-button v-if="isWritable" size="tiny" quaternary type="error"
                            @click="withdrawClaim(c)">withdraw</n-button>
                    </div>
                </n-alert>
                <n-form-item label="Statement" required>
                    <n-radio-group v-model:value="commitClaimDraft.verdict">
                        <n-radio value="MINE">This is mine</n-radio>
                        <n-radio value="NOT_MINE">This is not mine</n-radio>
                    </n-radio-group>
                    <template #feedback>
                        Claiming a commit makes it accountable. It does not certify the content, does not
                        change any release's lifecycle and is not a review — a rejected release stays
                        rejected. Disowning one leaves it unaccounted for and puts any lock waiting on it
                        in an administrator's hands.
                    </template>
                </n-form-item>
                <n-form-item label="Note">
                    <n-input v-model:value="commitClaimDraft.note" type="textarea" :rows="2"
                        placeholder="e.g. malformed trailer, corrected in the next commit"/>
                    <template #feedback>
                        Whether the claim means "fixed later" or "fine as it is" belongs here. There is no
                        pointer to a correcting commit on purpose: the correction is proven by the next
                        build running the same rule, not declared.
                    </template>
                </n-form-item>
                <n-space>
                    <n-button type="primary" @click="submitCommitClaim">Record</n-button>
                    <n-button @click="commitClaimModalOpen = false">Cancel</n-button>
                </n-space>
            </n-form>
        </n-modal>
</template>
    
<script lang="ts">
export default {
    name: 'ReleaseView'
}
</script>
<script lang="ts" setup>
import {
    documentFileUrl,
    documentVerdict,
    reviewItemLocation,
    reviewItemsOf,
    sortReviewItems,
    statusType,
    verdictType,
} from '@/utils/agentDocuments'
import { outcomeWord, specWord } from '@/utils/agentWords'
import { releaseActorLabel } from '@/utils/actorLabel'
import { useOrgKeyRefs } from '@/utils/useOrgKeyRefs'
import ChangelogView from '@/components/ChangelogView.vue'
import ComponentBranchesTable from '@/components/ComponentBranchesTable.vue'
import CreateArtifact from '@/components/CreateArtifact.vue'
import CreateDeliverable from '@/components/CreateDeliverable.vue'
import CreateRelease from '@/components/CreateRelease.vue'
import CreateSourceCodeEntry from '@/components/CreateSourceCodeEntry.vue'
import ComplianceDocumentSelect from '@/components/ComplianceDocumentSelect.vue'
import ReleaseSafetyContext from '@/components/ReleaseSafetyContext.vue'
import SafetyPendingBadge from '@/components/SafetyPendingBadge.vue'
import SbomScorePanel from '@/components/SbomScorePanel.vue'
import ArtifactScanStatusPanel from '@/components/ArtifactScanStatusPanel.vue'
import ReleaseSubmissionsPanel from '@/components/ReleaseSubmissionsPanel.vue'
import ReleaseFdaCheckPanel from '@/components/ReleaseFdaCheckPanel.vue'
import ConfirmOrgAssessmentsModal from '@/components/ConfirmOrgAssessmentsModal.vue'
import ReleaseReferencesPanel from '@/components/ReleaseReferencesPanel.vue'
import ReleaseMapPanel from '@/components/ReleaseMapPanel.vue'
import { submissionHistoryText, submissionsAvailable } from '@/utils/submissions'
import { historyActionColumn, historyScopeColumn } from '@/utils/releaseHistoryRender'
import VulnerabilityModal from '@/components/VulnerabilityModal.vue'
import { fetchWithAuth } from '../utils/fetchClient'
import { artifactDownloadUrl, artifactFileName, artifactMediaType, downloadArtifactBytes, saveBlob } from '@/utils/artifactDownload'
import gql from 'graphql-tag'
import graphqlClient from '../utils/graphql'
import { GET_VEX_PROPOSALS_BY_RELEASE } from '@/graphql/vexImport'
import ImportReleaseVexModal from './ImportReleaseVexModal.vue'
import commonFunctions, { SwalData } from '@/utils/commonFunctions'
import { hasLostStoredBom, artifactBelongsToForRow } from '@/utils/artifactNewVersion'
import { collectAddendumData } from '@/utils/addendumData'
import { renderAddendumCsv, addendumFileName } from '@/utils/addendumCsv'
import { renderAddendumPdfBlob, addendumPdfFileName, findUnrenderableText } from '@/utils/addendumPdf'
import { generateDeviceSupportStatement } from '@/utils/deviceSupportStatementExport'
import { releaseNarrativeVariables, releaseNarrativeDiffers } from '@/utils/releaseNarrativeInput'
import { UPDATE_RELEASE_NARRATIVE_GQL } from '@/utils/submissionNarrative'
import { supportExportFormats as supportExportFormatsFor, mediaTypeForBomType } from '@/utils/exportFormatSelection'
import type { ExportBomType, SupportExportFormat } from '@/utils/exportFormatSelection'
import { supportMetadataArg } from '@/utils/exportMetadataFallback'
import { useFileComponentsSwitch } from '@/utils/useFileComponentsSwitch'
import { useDevClassifiedSwitch } from '@/utils/useDevClassifiedSwitch'
import { SBOM_SCORE_PROFILES, buildReleaseScoreVariables, releaseScoreUsesDevSwitch } from '@/utils/sbomScore'
import { loadArtifactScanStatus, requeueArtifactScanFanOut, scanStatusSupported, notScannableTitle } from '@/utils/artifactScanStatus'
import { FDA_PROSE_MAX_LENGTH } from '@/utils/fdaProseInput'
import { formatNarrativeChange } from '@/utils/narrativeHistory'
import { generatedArtifactRows, belongsToLabel, syntheticArtifactsAvailable, syntheticHistoryText, generatedArtifactDownloadRef, generatedArtifactOrigin, packagePartsByArtifact, type PackagePartRef } from '@/utils/generatedArtifacts'
import { usePackageRoute, isRoutedReleaseView, selectedKindOf, selectedVersionOf } from '@/utils/packageRoute'
import { BOM_COMPONENTS_TAB, BomSubTab, bomSubTabFromQuery, defaultBomSubTab } from '@/utils/releaseTabs'
import { teaProfilesAvailable, teaSourceLabel } from '@/utils/teaProfile'
import { teaActLabel, teaActProgress, type TeaAct, teaPublishConfirm, teaHideConfirm, teaPublicUrlText, teaPublishSummary, teaCollectionRows, teaEntryRows,
    teaPublicationBanner, teaPublicationHistoryText, teaConcealedText, teaPublishedWithText, teaActErrorText,
    teaNoSbomConfirmAvailable, teaPublishVariables, teaNoAggregateText, type TeaReleaseWithoutSbom } from '@/utils/teaPublication'
import { loadTeaWithdrawn, teaMarkWithdrawn, teaWithdrawnNotice, TEA_WITHDRAWN_UNKNOWN, type TeaWithdrawnState } from '@/utils/teaWithdrawn'
import { runTeaPublishFlow } from '@/utils/teaPublishFlow'
import type { TeaShare } from '@/utils/teaPublication'
import { formatSupportWindow } from '@/utils/supportWindowDisplay'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { deviceWindowVariables } from '@/utils/deviceSupportWindowInput'
import graphqlQueries from '@/utils/graphqlQueries'
import submissionQueries from '@/utils/submissionQueries'
import { FDA_PREMARKET_SWITCH_OFF, fdaPremarketSwitchOf, FdaPremarketSwitchState } from '@/utils/fdaPremarketSwitch'
import { coverageDisplay } from '@/utils/supportCoverageDisplay'
import type { CoverageDisplay } from '@/utils/supportCoverageDisplay'
import { useBulkAttest, validateBulkInput, emptyBulkForm, groupNotWritten, bulkSupportVariables } from '@/utils/useBulkAttest'
import { hasOrgWrite, orgWriteSentence } from '@/utils/orgWrite'
import { GAP_EMPTY_LIST_TEXT, attestationOf, chipLabel, ruleRouteOf, supportFixLanding } from '@/utils/supportGaps'
import type { RulePrefill, SupportGapFact, SupportGapFilterInput, SupportGapGroup } from '@/utils/supportGaps'
import SupportGapEditor from './SupportGapEditor.vue'
import { canWriteFindingAnalysis } from '@/utils/assessmentFields'
import { componentPageWritable } from '@/utils/componentWrite'
import { SELECTOR_FORM_OPTIONS, SELECTOR_SCOPE_OPTIONS, SELECTOR_OVER_CAP_TEXT, emptySelectorChoice, fetchSelectorCount,
    isSelectorForm, selectorCountText, selectorLabel, selectorNoMatchText, selectorSkipNote, submitBySelector, validateSelector,
    SUPPLIER_SELECTOR_FORM_OPTIONS, SUPPLIER_SELECTOR_OVER_CAP_TEXT, SUPPLIER_SCOPE_OPTIONS, SUPPLIER_ORG_SCOPE_TEXT,
    SUPPLIER_SWEEP_EFFECT_TEXT, SUPPLIER_MAX_LENGTH, SUPPLIER_REASON_MAX_LENGTH, emptySupplierSelectorChoice,
    emptySupplierForm, submitSupplierBySelector, validateSupplierSweep, bulkConfirmLabel, bulkDialogTitle } from '@/utils/bulkSelectorForm'
import type { BulkSelectorChoice, BulkSupplierInput, SelectorCount } from '@/utils/bulkSelectorForm'
import { OVERLAY_LICENCE_MAX_LENGTH, OVERLAY_REASON_MAX_LENGTH, OVERLAY_SUPPLIER_MAX_LENGTH, loadComponentOverlay,
    overlayEditorAccess, overlayFormOf, overlaySendsAnything, overlayVariables, saveComponentOverlay,
    validateOverlay } from '@/utils/overlayInput'
import type { OverlayForm, StoredOverlay } from '@/utils/overlayInput'
import { OVERLAY_CLASSIFICATION_OPTIONS } from '@/utils/overlayRules'
import type { RuleOverlayView } from '@/utils/overlayRules'
import RuleValueLine from '@/components/RuleValueLine.vue'
import DocumentValueLine from '@/components/DocumentValueLine.vue'
import { OVERLAY_PRECEDENCE_SENTENCE, VENDORED_PRECEDENCE_SENTENCE } from '@/utils/documentValues'
import type { DocumentValues } from '@/utils/documentValues'
import { VENDORED_COPY_FROM_HINT, VENDORED_COPY_FROM_LABEL, VENDORED_EMPTY_TEXT, VENDORED_IDENTIFIER_NOTE,
    VENDORED_NO_SBOM_NOTE, VENDORED_ORG_WRITE_SENTENCE,
    copyVendoredDescription, describeVendored, describeVendoredVariables, loadUnidentifiedComponents,
    loadVendoredSupportDetail, openVendoredEditor as loadVendoredEditorSeed, removeVendored, validateVendoredDescribe,
    vendoredDescribeFormOf, vendoredLabel, vendoredNoSbomNote, vendoredPanelTitle, vendoredRemoveSentence,
    vendoredRowActions,
    vendoredSendsAnything, vendoredStateTag, VENDORED_LINE_MAX_LENGTH, VENDORED_TEXT_MAX_LENGTH } from '@/utils/vendoredComponents'
import type { VendoredDescribeForm, VendoredEditorSeed, VendoredRow } from '@/utils/vendoredComponents'
import { END_OF_SUPPORT_CODES, justifiedUnknownLabel, justifiedUnknownOptions } from '@/utils/justifiedUnknownLabels'
import MissingHashesPanel from '@/components/MissingHashesPanel.vue'
import BulkEcosystemFields from '@/components/BulkEcosystemFields.vue'
import BulkNeedsList from '@/components/BulkNeedsList.vue'
import BulkTextLabel from '@/components/BulkTextLabel.vue'
import { NEEDS_ORG_SCOPE_NOTE, NEEDS_SUPPLIER_NOTE, endOfSupportNeedRows, levelNeedRows, loadReleaseNeeds, matchingRows,
    needsShownNote, needsSummary, otherSupportNeedLine, supplierNeedRows, supportSweepKind } from '@/utils/bulkNeeds'
import type { ReleaseNeeds, ReleaseNeedsRow, SupportSweepKind } from '@/utils/bulkNeeds'
import { BULK_TEXT_LEGEND, EOS_UNKNOWN_TEXT_HELP, SUPPLIER_REASON_HELP, SUPPLIER_VALUE_HELP, SUPPORT_JUSTIFICATION_HELP,
    SUPPORT_PARTY_HELP, SUPPORT_PARTY_LABEL, SUPPORT_REASON_HELP } from '@/utils/bulkTextKinds'
import type { BulkAttestInput, BulkCollectResult, BulkOutcome, NotWrittenGroup } from '@/utils/useBulkAttest'
import { forecastSweep, eosSweepCountLine, bulkConfirmSkipLine, bulkConfirmWithdrawnLine, bulkResultWithdrawnLine } from '@/utils/bulkSweepForecast'
import type { SweepForecast } from '@/utils/bulkSweepForecast'
import { useAttestationForm } from '@/utils/useAttestationForm'
import type { AttestTarget } from '@/utils/useAttestationForm'
import type { LevelOfSupport, SupportMilestoneType, SupportParty } from '@/utils/supportAttestationInput'
import { LEVEL_OF_SUPPORT_OPTIONS, levelOfSupportLabel, SUPPORT_CLAIM_CONFLICT_WARNING } from '@/utils/supportAttestationInput'
import { loadSbomComponentSupportDetail } from '@/utils/sbomComponentSupportDetail'
import { setSbomComponentSupportVars, setVendoredComponentSupportVars } from '@/utils/setSbomComponentSupport'
import { useReleaseSupportCoverage } from '@/utils/useReleaseSupportCoverage'
import { useReleaseDeclaredLicense } from '@/utils/useReleaseDeclaredLicense'
import { loadReleaseTagKeyOptions } from '@/utils/releaseTagKeyOptions'
import { useReleaseDisplayedVersion } from '@/utils/useReleaseDisplayedVersion'
import { useTabsActiveInView } from '@/utils/useTabsActiveInView'
import type { TabsScrollInst } from '@/utils/useTabsActiveInView'
import { DISPLAYED_VERSION_CLEAR, DISPLAYED_VERSION_CLEARED, DISPLAYED_VERSION_HINT, DISPLAYED_VERSION_INTRO,
    DISPLAYED_VERSION_MAX_LENGTH, DISPLAYED_VERSION_PLACEHOLDER, DISPLAYED_VERSION_SAVE, DISPLAYED_VERSION_SAVED,
    DISPLAYED_VERSION_SHIPPED_NOTE, displayedVersionHistoryText, isShippedOrLater } from '@/utils/displayedVersion'
import { EXPRESSION_HINT, RELEASE_CLEARED, RELEASE_INTRO, RELEASE_PLACEHOLDER, RELEASE_SAVED, UNSUPPORTED_NOTE,
    effectiveLicenseLine, licenseUrlHref } from '@/utils/declaredLicense'
import { useExportSupportSwitch } from '@/utils/useExportSupportSwitch'
import { useSbomComponentsPaging } from '@/utils/useSbomComponentsPaging'
import { useReleaseSbomScore } from '@/utils/useReleaseSbomScore'
import { exportSigningLine as signingLineFor, signatureStatus } from '@/utils/sbomSigning'
import type { ExportMediaType, SignedStatus } from '@/utils/sbomSigning'
import type { SupportAttestationFilter } from '@/utils/sbomComponentsQuery'
import { BULK_NEEDS_ALL_TEXT, FINDINGS_FILTER_OPTIONS, SAFETY_FILTER_OPTIONS, safetyIncompleteText, sbomComponentGraphRoute } from '@/utils/sbomComponentColumns'
import { sbomExtraColumns } from './sbomComponentColumnsRender'
import { GlobeAdd24Regular, Info24Regular, Edit24Regular } from '@vicons/fluent'
import { Bell, Check, CirclePlus, ClipboardCheck, Copy, Download, Edit, Eye, EyeOff, GitCompare, Link, ReportAnalytics, Stethoscope, Tag, Trash, Refresh, WorldUpload, X } from '@vicons/tabler'
import { Icon } from '@vicons/utils'
import { BoxArrowUp20Regular, Info20Regular, Copy20Regular, QuestionCircle20Regular, ChevronLeft20Regular, ChevronRight20Regular } from '@vicons/fluent'
import { UpCircleOutlined } from '@vicons/antd'
import type { SelectOption } from 'naive-ui'
import { DEVICE_RISK_DETAIL, DEVICE_RISK_LABEL, isDeviceRiskFlagged } from '@/utils/supportStatusTag'
import { renderSupportCell } from '@/utils/supportCellRender'
import { NAlert, NBadge, NProgress, NCheckbox, NButton, NCard, NCheckboxGroup, NDataTable, NDropdown, NForm, NFormItem, NRadio, NRadioGroup, NRadioButton, NSelect, NSpin, NSpace, NTabPane, NTabs, NTag, NText, NTooltip, NUpload, NIcon, NGrid, NGridItem as NGi, NInputGroup, NInput, NSwitch, NDatePicker, useNotification, useLoadingBar, NotificationType, DataTableColumns, NModal, NDynamicInput, NDescriptions, NDescriptionsItem, NCollapse, NCollapseItem } from 'naive-ui'
import { vTabsA11y } from '@/utils/tabsA11y'
import Swal from 'sweetalert2'
import { ComputedRef, Ref, computed, h, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import type { Component } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { useStore } from 'vuex'
import { documentRoundView, holdsDocuments } from '@/utils/agentDocumentsView'
import { summarise } from '@/utils/agentElementChecks'
import constants from '@/utils/constants'
import { DownloadLink} from '@/utils/commonTypes'
import { ReleaseVulnerabilityService } from '@/utils/releaseVulnerabilityService'
import type { FindingSortKey } from '@/utils/metrics'
import { cvssBandOf, cvssPillOf, epssPillOf } from '@/utils/vulnScoreDisplay'
import { getReleaseScanStatus, isDtrackConfiguredForOrg, collectArtifactsForStatus, ownFileNotScanned, showsScanBadge, scanBadgeBackground, type ReleaseScanStatus } from '@/utils/releaseScanStatus'
import { scanBlockedText, type DtrackKeyState } from '@/utils/dtrackKeyState'
import { loadEnrichmentWaitsForBear, waitsForBear, BEAR_HOLD_LABEL, BEAR_HOLD_MESSAGE, BEAR_HOLD_DETAIL, BEAR_HOLD_TITLE, BEAR_HOLD_ADMIN_LINK, BEAR_HOLD_NON_ADMIN } from '@/utils/bearEnrichmentHold'
import { resolveApprovalRoles } from '@/utils/approvalRoles'
import { isLockedByOwnVote, isVotingClosed, myVotes, othersVoteCounts, VOTING_CLOSED_TITLE } from '@/utils/approvalMatrix'
import { exportFindingsToPdf } from '@/utils/pdfExport'
import { lifecycleLabel } from '@/utils/lifecycle'
import UpstreamIngestedMarker from '@/components/upstream/UpstreamIngestedMarker.vue'
import { isSnapshotArtifact, upstreamSourcesAvailable } from '@/utils/upstream'
import { PackageURL } from 'packageurl-js'
import { componentSettingsRoute } from '@/utils/componentPageTab'

const route = useRoute()    
const router = useRouter()
const store = useStore()
const notification = useNotification()
const loadingBar = useLoadingBar()
const notify = async function (type: NotificationType, title: string, content: string, duration = 3500) {
    notification[type]({
        content: content,
        meta: title,
        // 0 means it stays until dismissed: a withheld promotion is something the reader has to
        // act on, and 3.5 seconds is long enough to miss.
        duration: duration === 0 ? undefined : duration,
        keepAliveOnHover: true
    })
}

const myUser = store.getters.myuser
const myorg: ComputedRef<any> = computed((): any => store.getters.myorg)

// Label shown on the "Branch / <label>" column in ComponentBranchesTable
// for product releases. Org terminology can override the default.
const featureSetLabel = computed(() => myorg.value?.terminology?.featureSetLabel || 'Feature Set')

const users: Ref<any[]> = ref([])
// the org's keys, so a key actor in the history reads as a key label; loaded with the History tab, for admins only
const { orgKeys, load: loadOrgKeyRefs } = useOrgKeyRefs((org) => store.dispatch('fetchApiKeyRefsOfOrg', org))
const acollections: Ref<any[]> = ref([])
const combinedHistoryEvents: Ref<any[]> = ref([])

async function loadUsers() {
    if (release.value && release.value.orgDetails && release.value.orgDetails.uuid) {
        users.value = await store.dispatch('fetchUsers', release.value.orgDetails.uuid)
    }
}

// The server's apiKeys gate is ADMIN (or a global admin); anyone else keeps the short-id label.
async function loadOrgKeys() {
    await loadOrgKeyRefs(release.value?.orgDetails?.uuid, isOrgAdmin.value || !!store.getters.myuser?.isGlobalAdmin)
}

async function loadAcollections() {
    if (!release.value || !release.value.uuid) return
    try {
        const response = await graphqlClient.query({
            query: gql`
                query GetAcollectionsOfRelease($releaseUuid: ID!) {
                    getAcollectionsOfRelease(releaseUuid: $releaseUuid) {
                        uuid
                        release
                        org
                        version
                        updateReason
                        updatedDate
                        artifacts {
                            artifactUuid
                            version
                            type
                            artifactDetails {
                                uuid
                                type
                                specVersion
                                serializationFormat
                                bomFormat
                                displayIdentifier
                                version
                                tags { key value removable }
                                digestRecords { algo digest scope }
                                downloadLinks { uri content }
                                notes
                                internalBom { id belongsTo }
                            }
                        }
                        whoUpdated {
                            createdType
                            lastUpdatedBy
                        }
                    }
                }
            `,
            variables: { releaseUuid: release.value.uuid },
            fetchPolicy: 'no-cache'
        })
        acollections.value = response.data.getAcollectionsOfRelease || []
        buildCombinedHistory()
    } catch (e) {
        console.error('Failed to fetch acollections:', e)
    }
}

/**
 * Renders the backend's compact support-window string ("eos=2030-06-30, eol=null") as
 * something a person reads. Kept lenient: an unrecognised shape is shown verbatim rather
 * than dropped, because a history row that silently omits what it recorded is worse than
 * an ugly one.
 */
/**
 * The device support window, edited independently of the release body.
 *
 * NARROW PARTIAL, not the whole release: the save sends { uuid, eos, eol, clearEos,
 * clearEol } and nothing else. That matters beyond tidiness -- updateRelease treats a null
 * list as "no change" (Utils.diffUuidLists), so omitting artifacts and commits leaves them
 * attached, whereas posting a whole stale release object could detach them.
 *
 * It also sidesteps the DRAFT gate in save(), correctly. That gate protects a release's
 * CONTENTS once assembled; a support window is the opposite kind of fact -- declared after
 * assembly and revised as the device ages.
 *
 * There IS a server-side lifecycle gate -- the resolver calls the 2-arg updateRelease
 * overload, which is UpdateReleaseStrength.DRAFT_ONLY. It does not fire here only because
 * ReleaseDto.isAssemblyRequested trips on parentReleases / sourceCodeEntry / commits /
 * inbound / outboundDeliverables, none of which this narrow payload sends. That is the
 * load-bearing reason to keep the payload narrow: WIDENING IT ARMS THE GATE and an
 * assembled release stops accepting window edits.
 */
const deviceWindow = reactive({ eos: null as string | null, eol: null as string | null })
const deviceWindowBaseline = reactive({ eos: null as string | null, eol: null as string | null })
const savingDeviceWindow: Ref<boolean> = ref(false)
const deviceWindowError: Ref<string | null> = ref(null)

const deviceWindowDirty: ComputedRef<boolean> = computed((): boolean =>
    deviceWindow.eos !== deviceWindowBaseline.eos || deviceWindow.eol !== deviceWindowBaseline.eol)

function seedDeviceWindow () {
    // UNDEFINED means the query did not ask for the field; NULL means the server says it is
    // not declared. Coercing the first to the second blanks a stored window and greys out
    // Save, so the editor looks permanently broken while the value sits safely in the
    // database. Both release queries select eos/eol now, so this should be unreachable --
    // it is here because it was NOT unreachable an hour ago, and a third query would
    // reintroduce it silently.
    const r: any = updatedRelease.value
    if (r?.eos !== undefined) deviceWindow.eos = r.eos || null
    if (r?.eol !== undefined) deviceWindow.eol = r.eol || null
    deviceWindowBaseline.eos = deviceWindow.eos
    deviceWindowBaseline.eol = deviceWindow.eol
    deviceWindowError.value = null
}

/**
 * The per-release FDA assessment narrative override.
 *
 * NULL MEANS INHERIT, not empty, which is why the form distinguishes "no override" from "an
 * override that happens to be blank" -- the latter cannot exist, because a supplied empty
 * string is how the server is told to clear.
 */
const releaseNarrative: Ref<string> = ref('')
/**
 * What the server last confirmed. Refreshed from the MUTATION RESPONSE, never only from a
 * follow-up read: on the org prose form that mistake meant a failed re-read reported a
 * committed save as failed AND left the baseline stale, so the operator's next clear was
 * silently omitted while the server kept the text.
 */
const releaseNarrativeBaseline: Ref<string> = ref('')
const savingReleaseNarrative: Ref<boolean> = ref(false)
const releaseNarrativeError: Ref<string | null> = ref(null)

const releaseNarrativeDirty: ComputedRef<boolean> = computed((): boolean =>
    releaseNarrativeDiffers(releaseNarrative.value, releaseNarrativeBaseline.value))

/** Whether this release currently overrides, as opposed to inheriting. */
const releaseNarrativeIsOverridden: ComputedRef<boolean> = computed((): boolean =>
    !!(releaseNarrativeBaseline.value || '').trim())

/**
 * The org-level default of the RELEASE's organization, shown read-only so the author sees what an
 * override replaces, and offered by the submission narrative prompt. It is the release's org, not
 * the one selected in the UI: the server resolves the narrative with the release's org, so a default
 * of another org would be offered and then not used. The selected org's settings are already in the
 * store; another org's are read from the organizations list the org-settings surfaces use (the
 * single-org query answers null there). Empty when that org's settings are not readable.
 */
const releaseOrgNarrative: Ref<{ org: string, text: string }> = ref({ org: '', text: '' })
const orgNarrativeDefault: ComputedRef<string> = computed((): string => {
    const org = updatedRelease.value?.org || updatedRelease.value?.orgDetails?.uuid || ''
    if (org && org === store.getters.myorg?.uuid) return store.getters.myorg?.settings?.fdaAssessmentNarrative || ''
    return releaseOrgNarrative.value.org === org ? releaseOrgNarrative.value.text : ''
})
async function loadReleaseOrgNarrative () {
    const org = updatedRelease.value?.org || updatedRelease.value?.orgDetails?.uuid || ''
    if (!org || org === store.getters.myorg?.uuid || releaseOrgNarrative.value.org === org) return
    try {
        const resp: any = await graphqlClient.query({
            query: gql`query releaseOrgNarrative { organizations { uuid settings { fdaAssessmentNarrative } } }`,
            fetchPolicy: 'no-cache'
        })
        const found = (resp.data?.organizations || []).find((o: any) => o.uuid === org)
        releaseOrgNarrative.value = { org, text: found?.settings?.fdaAssessmentNarrative || '' }
    } catch (err: any) {
        console.warn('Failed to read the organization narrative default of the release', err)
        releaseOrgNarrative.value = { org, text: '' }
    }
}

/**
 * The declared licence for this release (SCORE-42, design ADR-4 and ADR-8). Its state is the
 * composable's, which resets and fences it across releases: this view is reused on navigation.
 */
const releaseLicenseState = useReleaseDeclaredLicense(graphqlClient as any, {
    onUnsupported: () => store.commit('SET_DECLARED_LICENSE_SUPPORTED', false)
})
const releaseLicense = releaseLicenseState.override
const releaseLicenseBaseline = releaseLicenseState.baseline
const releaseLicenseEffective = releaseLicenseState.effective
const releaseLicenseLoaded = releaseLicenseState.loaded
const savingReleaseLicense = releaseLicenseState.saving
const releaseLicenseError = releaseLicenseState.error
const releaseLicenseDirty = releaseLicenseState.dirty
const releaseLicenseIsOverridden = releaseLicenseState.isOverridden
const declaredLicenseSupported: ComputedRef<boolean> = computed((): boolean =>
    store.state.declaredLicenseSupported !== false)

/**
 * The displayed version of this release (FDAW-74 3.7): the composable's state, reset and fenced
 * across releases as the licence block's is.
 */
const releaseDisplayedVersionState = useReleaseDisplayedVersion(graphqlClient as any)
const releaseDisplayedVersion = releaseDisplayedVersionState.value
const releaseDisplayedVersionLoaded = releaseDisplayedVersionState.loaded
const savingReleaseDisplayedVersion = releaseDisplayedVersionState.saving
const releaseDisplayedVersionError = releaseDisplayedVersionState.error
const releaseDisplayedVersionDirty = releaseDisplayedVersionState.dirty
const releaseDisplayedVersionIsSet = releaseDisplayedVersionState.isSet

async function saveReleaseDisplayedVersion (clear: boolean) {
    const outcome = await releaseDisplayedVersionState.save(clear)
    if (outcome === 'saved') notify('success', 'Saved', DISPLAYED_VERSION_SAVED)
    else if (outcome === 'cleared') notify('success', 'Saved', DISPLAYED_VERSION_CLEARED)
}

async function saveReleaseLicense (clear: boolean) {
    const outcome = await releaseLicenseState.save(clear)
    // Worded from the refreshed baseline, which the composable maps to saved or cleared.
    if (outcome === 'saved') notify('success', 'Saved', RELEASE_SAVED)
    else if (outcome === 'cleared') notify('success', 'Saved', RELEASE_CLEARED)
}

function seedReleaseNarrative () {
    // UNDEFINED means the query did not ask; NULL means the server says there is no
    // override. Same distinction the device window needs, and for the same reason: coercing
    // the first to the second blanks a stored value and greys out Save. Both release queries
    // select the field now, and the drift spec asserts the pairing.
    const r: any = updatedRelease.value
    if (r?.fdaAssessmentNarrative !== undefined) {
        releaseNarrative.value = r.fdaAssessmentNarrative || ''
    }
    releaseNarrativeBaseline.value = releaseNarrative.value
    releaseNarrativeError.value = null
}

async function saveReleaseNarrative () {
    savingReleaseNarrative.value = true
    releaseNarrativeError.value = null
    try {
        const vars = releaseNarrativeVariables(
            updatedRelease.value.uuid,
            updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid,
            releaseNarrative.value, releaseNarrativeBaseline.value)
        // Null means the form is not dirty. Firing a mutation anyway would append nothing on
        // the server (it diffs too) but would still cost a round trip and a toast claiming
        // something happened.
        if (!vars) return
        const resp = await graphqlClient.mutate({
            mutation: UPDATE_RELEASE_NARRATIVE_GQL,
            variables: { release: vars }
        })
        // From the mutation's OWN response, before anything that can throw. The write has
        // committed; this is the truth and it is already in hand.
        const saved = (resp?.data as any)?.updateRelease
        if (saved) {
            releaseNarrative.value = saved.fdaAssessmentNarrative || ''
            releaseNarrativeBaseline.value = releaseNarrative.value
            // INSIDE the guard, and worded from the REFRESHED baseline. Outside it, an empty
            // response left the baseline at its pre-save value, so authoring a narrative
            // reported "cleared" and clearing one reported "updated" -- a confident sentence
            // stating the opposite of what the operator had just done. OrgSettings gets this
            // right with the same else-branch.
            notify('success', 'Saved', releaseNarrativeBaseline.value
                ? 'Release cover summary updated.'
                : 'Release cover summary cleared; this release now inherits the organization default.')
        } else {
            notify('warning', 'Save Warning', 'Save completed but no response received.')
        }
    } catch (err: any) {
        releaseNarrativeError.value = commonFunctions.extractGraphQLErrorMessage(err)
    } finally {
        savingReleaseNarrative.value = false
    }

    // Outside the try: a refetch keeps the rest of the page in step, but the save has already
    // been reported from the mutation response, so a refetch failure must not be dressed up
    // as a failed save.
    try {
        await fetchRelease()
    } catch (e) {
        // The justification itself is correct on screen; the surrounding page may be stale.
    }
}

async function saveDeviceWindow () {
    savingDeviceWindow.value = true
    deviceWindowError.value = null
    try {
        // Baseline diff, same shape as the prose form. A date that did not change is
        // omitted; one that was SET and is now empty sends its clear flag, because null on
        // this path means "keep" -- the backend reads clearEos/clearEol as the explicit
        // signal and nothing else can express it.
        // org is ID! on ReleaseInput, so even the narrowest partial must carry it -- a
        // {uuid, eos} payload is rejected at GraphQL validation before the resolver is
        // reached. Everything else is still omitted, which is what keeps artifacts and
        // commits attached (updateRelease treats a null list as no change).
        const vars = deviceWindowVariables(
            updatedRelease.value.uuid,
            updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid,
            deviceWindow, deviceWindowBaseline)
        const resp = await graphqlClient.mutate({
            mutation: gql`
                mutation updateDeviceSupportWindow($release: ReleaseInput!) {
                    updateRelease(release: $release) { uuid eos eol }
                }`,
            variables: { release: vars }
        })
        // From the mutation's OWN response, BEFORE anything that can throw. The write has
        // committed; this is now the truth, and it is already in hand. Refreshing via the
        // refetch instead meant a refetch failure left the baseline stale on a committed
        // write -- and the user could then not even clear the date they had just set,
        // because dirty was false and Save was disabled with nothing explaining why.
        const saved = (resp?.data as any)?.updateRelease
        if (saved) {
            deviceWindow.eos = saved.eos || null
            deviceWindow.eol = saved.eol || null
            deviceWindowBaseline.eos = deviceWindow.eos
            deviceWindowBaseline.eol = deviceWindow.eol
        }
        notify('success', 'Saved', 'Device support window updated.')
    } catch (err: any) {
        // The SERVER's message, verbatim. The coherence rule (eos must not be after eol)
        // is enforced for every writer, not just this form, so pre-validating here would
        // invent a SECOND wording that could drift from the enforced one. Note the server
        // already has two: this inline guard, and validateReleaseData, which prefixes
        // "Release ". Only the inline path is reachable from this form, so no operator sees
        // both -- but do not read this as there being one canonical message.
        deviceWindowError.value = commonFunctions.extractGraphQLErrorMessage(err)
    } finally {
        savingDeviceWindow.value = false
    }

    // Deliberately outside the try: a refetch keeps the rest of the page in step, but the
    // save above has already been reported from the mutation's own response, so a refetch
    // failure must not be dressed up as a failed save.
    try {
        await fetchRelease()
    } catch (e) {
        // The window itself is correct on screen; the surrounding page may be stale.
    }
}

function buildCombinedHistory() {
    const events: any[] = []
    
    // Add release update events, filtering out ARTIFACT scope
    if (release.value && release.value.updateEvents) {
        release.value.updateEvents.forEach((event: any) => {
            if (event.rus !== 'ARTIFACT') {
                events.push({
                    date: event.date,
                    rua: event.rua,
                    rus: event.rus,
                    objectId: event.objectId,
                    oldValue: event.oldValue,
                    newValue: event.newValue,
                    message: event.message,
                    wu: event.wu,
                    source: 'release'
                })
            }
        })
    }
    
    // Sort acollections by version to compare consecutive ones
    const sortedAcollections = [...acollections.value].sort((a, b) => a.version - b.version)
    
    // Compare consecutive acollections to find artifact changes
    for (let i = 1; i < sortedAcollections.length; i++) {
        const prevAc = sortedAcollections[i - 1]
        const currAc = sortedAcollections[i]
        
        if (currAc.updateReason === 'INITIAL_RELEASE') continue
        
        const prevArtifacts = prevAc.artifacts || []
        const currArtifacts = currAc.artifacts || []
        
        // Create maps for easy lookup
        const prevMap = new Map(prevArtifacts.map((a: any) => [a.artifactUuid, a]))
        const currMap = new Map(currArtifacts.map((a: any) => [a.artifactUuid, a]))
        
        // Find added artifacts (in current but not in previous)
        currArtifacts.forEach((art: any) => {
            if (!prevMap.has(art.artifactUuid)) {
                events.push({
                    date: currAc.updatedDate,
                    rua: 'ADDED',
                    rus: 'ARTIFACT',
                    artifact: art,
                    wu: currAc.whoUpdated,
                    source: 'acollection'
                })
            }
        })
        
        // Find removed artifacts (in previous but not in current)
        prevArtifacts.forEach((art: any) => {
            if (!currMap.has(art.artifactUuid)) {
                events.push({
                    date: currAc.updatedDate,
                    rua: 'REMOVED',
                    rus: 'ARTIFACT',
                    artifact: art,
                    wu: currAc.whoUpdated,
                    source: 'acollection'
                })
            }
        })
        
        // Find updated artifacts (same UUID but different version)
        currArtifacts.forEach((art: any) => {
            const prevArt = prevMap.get(art.artifactUuid)
            if (prevArt && prevArt.version !== art.version) {
                events.push({
                    date: currAc.updatedDate,
                    rua: 'UPDATED',
                    rus: 'ARTIFACT',
                    artifact: art,
                    wu: currAc.whoUpdated,
                    source: 'acollection'
                })
            }
        })
    }
    
    // Sort by date descending
    events.sort((a, b) => {
        const dateA = new Date(a.date).getTime()
        const dateB = new Date(b.date).getTime()
        return dateB - dateA
    })
    
    combinedHistoryEvents.value = events
}

// labels are computed once per actor until the users or the keys change: a history table renders many rows
const actorLabels = computed(() => {
    void users.value
    void orgKeys.value
    return new Map<string, string>()
})

function resolveUserById(uuid: string, createdType?: string): string {
    const cache = actorLabels.value
    const cacheKey = (createdType ?? '') + ':' + uuid
    let label = cache.get(cacheKey)
    if (label === undefined) {
        label = releaseActorLabel(uuid, createdType, users.value, orgKeys.value)
        cache.set(cacheKey, label)
    }
    return label
}

const copyToClipboard = async function (text: string) {
    try {
        navigator.clipboard.writeText(text);
        notify('success', 'Copied', 'Successfully copied: ' + text)
    } catch (e) {
        notify('error', 'Failed', 'Failed to copy text')
        console.error(e)
    }
}
const props = defineProps<{
    uuidprop?: string
    orgprop?: string
}>()

const emit = defineEmits(['approvalsChanged', 'closeRelease', 'navigate'])

const lifecycleOptions = constants.LifecycleOptions

function resolveLifecycleLabel (lifecycle: string) {
    if (!lifecycle) return ''
    return lifecycleOptions.find((option: any) => option.key === lifecycle)?.label || lifecycle
}

const releaseLifecycleSelectOptions = computed(() => lifecycleOptions.map((option: any) => ({
    label: option.label,
    value: option.key
})))

const vdrLifecycleSelectOptions = computed(() => {
    const events = release.value?.updateEvents || []
    const seen = new Set<string>()
    const opts: { label: string, value: string }[] = []
    events.forEach((event: any) => {
        if (event.rus === 'LIFECYCLE' && event.rua === 'CHANGED' && event.newValue && !seen.has(event.newValue)) {
            seen.add(event.newValue)
            opts.push({ label: resolveLifecycleLabel(event.newValue), value: event.newValue })
        }
    })
    // Include the current lifecycle if it was never recorded as a CHANGED event
    // (e.g. releases created directly in ASSEMBLED state via CLI have no transition event)
    const currentLifecycle = release.value?.lifecycle
    if (currentLifecycle && !seen.has(currentLifecycle)) {
        opts.push({ label: resolveLifecycleLabel(currentLifecycle), value: currentLifecycle })
    }
    return opts.length > 0 ? opts : releaseLifecycleSelectOptions.value
})

const approvalEventSelectOptions = computed(() => {
    const events = updatedRelease.value?.approvalEvents || []
    const uniqueMap = new Map<string, { label: string, value: string }>()
    events.forEach((event: any) => {
        if (!event?.approvalEntry) return
        if (uniqueMap.has(event.approvalEntry)) return
        const entryName = event.approvalEntryName || 'Approval Entry'
        const roleSuffix = event.approvalRoleId ? ` — ${event.approvalRoleId}` : ''
        uniqueMap.set(event.approvalEntry, {
            label: `${entryName}${roleSuffix}`,
            value: event.approvalEntry
        })
    })
    return Array.from(uniqueMap.values())
})

onMounted(async () => {
    loadingBar.start()
    isProductRelease.value = await detectIsProduct()
    await fetchRelease()
    // AFTER fetchRelease, never before: the baseline has to reflect what the server holds,
    // and seeding against an empty release would show a declared window as blank and then
    // treat re-typing it as a change.
    seedDeviceWindow()
    seedReleaseNarrative()
    // Not awaited, and it never rejects: keys, the Dependency-Track flag and polling never wait
    // on the licence block.
    void releaseLicenseState.load(updatedRelease.value.uuid, updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid)
    void releaseDisplayedVersionState.load(updatedRelease.value.uuid, updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid)
    await fetchReleaseKeys()
    await loadDtrackConfigured()
    void loadBearHold()
    if (hasPendingStatuses()) ensureStatusPolling()
    isLoading.value = false
    loadingBar.finish()
    await openLinkedSubTab()
})

// ?tab=vex (the "Imported from a VEX" history link, FDAW-175 3.9) and ?tab=safety open their BOM Components sub-tab (SAFE-74)
async function openLinkedSubTab () {
    const linkedSubTab = bomSubTabFromQuery(route, props.uuidprop)
    if (!linkedSubTab || isDocumentRound.value) return
    bomSubTab.value = linkedSubTab
    activeTab.value = BOM_COMPONENTS_TAB
    await handleTabSwitch(BOM_COMPONENTS_TAB)
}
// a same-path link (the findings dialog's "Imported from a VEX") changes only the query: the view is not remounted
watch(() => route.query?.tab, () => { if (!isLoading.value) openLinkedSubTab() })

/**
 * A bulk sweep writes a regulatory claim across thousands of components in batches, with no
 * bulk undo and no way to abort a batch already sent. Leaving mid-sweep discards the outcome
 * report -- which components failed, whether a colleague raced the walk -- for writes that
 * have already landed. The browser only allows a generic prompt here; that is enough.
 */
function warnOnLeaveDuringSweep (e: BeforeUnloadEvent) {
    if (!bulk.submitting.value) return
    e.preventDefault()
    e.returnValue = ''
}

onMounted(() => window.addEventListener('beforeunload', warnOnLeaveDuringSweep))

onUnmounted(() => {
    // Cancels the search debounce and fences in-flight responses, so a trailing keystroke
    // cannot fire a query, or notify an error toast, against a component that is gone.
    sbomPaging.dispose()
    stopStatusPolling()
    window.removeEventListener('beforeunload', warnOnLeaveDuringSweep)
})

const pullRequest: ComputedRef<any> = computed((): any => {
    let pullRequest = null
    pullRequest = release.value.branchDetails.pullRequests && release.value.branchDetails.pullRequests.length ? release.value.branchDetails.pullRequests.find((pr: any) => pr.commits && pr.commits.includes(release.value.sourceCodeEntry)) : null
    return pullRequest || null
})


const releaseUuid: Ref<string> = ref(props.uuidprop ?? route.params.uuid.toString())
const release: Ref<any> = ref({})

// Upstream sources (ReARM Pro): the marker of a release an upstream source ingested, shown only
// behind the edition gate; it reads its own data and names the artifacts of the ingested snapshot,
// which the artifact table keeps read-only.
const upstreamMarkerAvailable = computed((): boolean => upstreamSourcesAvailable(store.getters.myuser?.installationType))
const upstreamMarkerOrg = computed((): string => release.value?.orgDetails?.uuid || release.value?.org || '')
const snapshotArtifacts: Ref<ReadonlySet<string>> = ref(new Set<string>())
function onSnapshotArtifacts (artifacts: string[]) {
    snapshotArtifacts.value = new Set(artifacts)
}
/** A document round's release (RD2-24): shown as the round, without the software panels. */
const isDocumentRound = computed(() => !!release.value?.document)
const roundTask = ref<any>(null)
const roundElementChecks = computed(() => {
    const report = (roundTask.value?.elementChecks ?? []).find((c: any) => c?.scope?.checked === release.value?.uuid)
    if (!report) return null
    const s = summarise(report)
    return { pass: s.pass, fail: s.fail, skip: s.skip, blockingFailed: s.blockingFailed.length }
})
const documentRound = computed(() => documentRoundView(release.value, roundTask.value,
    release.value?.orgDetails?.uuid ?? release.value?.org ?? null, roundElementChecks.value))
watch(() => release.value?.document?.task, async (task) => {
    roundTask.value = null
    if (!task) return
    roundTask.value = await store.dispatch('fetchDocumentRoundTask', task).catch(() => null)
})

// Document releases: the review item index rendered as a table when this release carries one.
const documentReviewItems = computed(() => sortReviewItems(reviewItemsOf(release.value)))

const reviewItemColumns = computed<DataTableColumns<any>>(() => [
    { title: 'ID', key: 'id', render: (f: any) => h('code', { style: 'font-size: 11px;' }, f.id ?? '') },
    { title: 'P', key: 'priority', width: 50 },
    {
        title: 'Status',
        key: 'status',
        render: (f: any) => h(NTag, { size: 'small', type: statusType(f.status) },
            { default: () => f.status ?? '' }),
    },
    { title: 'Title', key: 'title' },
    {
        title: 'Where',
        key: 'location',
        render: (f: any) => h('code', { style: 'font-size: 11px;' }, reviewItemLocation(f)),
    },
])
const updatedRelease: Ref<any> = ref({})

const releaseVexProposals: Ref<any[]> = ref([])
const releaseVexLoading: Ref<boolean> = ref(false)

// Group proposals by 5-tuple (scope, scopeUuid, location, findingId, findingType).
// Head selection within a group: any PENDING proposal wins (it needs review and shouldn't
// hide under an ACCEPTED). Otherwise, the most-recently-acted proposal is the head; older
// proposals (any status) fall into the expandable audit trail.
// Outer ordering: groups whose head is PENDING sort first (review-needed at top), then by
// head's actedAt descending.
function actableRank (p: any): number {
    if (p.status === 'PENDING') return 3
    if (p.status === 'ACCEPTED') return 2
    return 1
}
function compareInGroup (a: any, b: any): number {
    const r = actableRank(b) - actableRank(a)
    if (r !== 0) return r
    return (b.actedAt ?? '').localeCompare(a.actedAt ?? '')
}
const releaseVexGrouped = computed(() => {
    const groups = new Map<string, any[]>()
    for (const p of releaseVexProposals.value) {
        const key = `${p.scope}|${p.scopeUuid}|${p.location}|${p.findingId}|${p.findingType}`
        if (!groups.has(key)) groups.set(key, [])
        groups.get(key)!.push(p)
    }
    const out: any[] = []
    for (const list of groups.values()) {
        list.sort(compareInGroup)
        const head = { ...list[0], history: list.slice(1) }
        out.push(head)
    }
    out.sort((a, b) => {
        const r = actableRank(b) - actableRank(a)
        if (r !== 0) return r
        return (b.actedAt ?? '').localeCompare(a.actedAt ?? '')
    })
    return out
})

const releaseVexColumns = [
    {
        type: 'expand' as const,
        expandable: (row: any) => row.history && row.history.length > 0,
        renderExpand: (row: any) => h('div', { style: 'padding: 8px 16px; background: #fafafa;' }, [
            h('div', { style: 'font-weight: 600; margin-bottom: 6px;' }, `${row.history.length} earlier accept${row.history.length === 1 ? '' : 's'} for this finding+scope (audit trail)`),
            ...row.history.map((h_: any) => h('div', { style: 'font-family: monospace; font-size: 12px; color: #555;' },
                `${new Date(h_.actedAt).toLocaleString()} — state=${h_.analysisState} — issuer=${h_.issuerClass ?? '—'} — artifact=${(h_.sourceArtifact ?? '').substring(0, 8)} — proposal=${(h_.uuid ?? '').substring(0, 8)}`
            )),
        ]),
    },
    {
        title: 'Acted at',
        key: 'actedAt',
        defaultSortOrder: 'descend' as const,
        sorter: (a: any, b: any) => (a.actedAt ?? '').localeCompare(b.actedAt ?? ''),
        render: (row: any) => row.actedAt ? new Date(row.actedAt).toLocaleString() : '—',
    },
    {
        title: 'Finding',
        key: 'findingId',
        sorter: (a: any, b: any) => (a.findingId ?? '').localeCompare(b.findingId ?? ''),
    },
    { title: 'Component', key: 'location' },
    { title: 'State', key: 'analysisState' },
    {
        title: 'Scope',
        key: 'scope',
        render: (r: any) => `${r.scope}${r.demotionReason ? ' ⚠' : ''}`,
    },
    {
        title: 'Status',
        key: 'status',
        render: (r: any) => {
            const type = r.status === 'ACCEPTED' ? 'success'
                : r.status === 'PENDING' ? 'warning'
                    : r.status === 'REJECTED' ? 'error'
                        : 'default'
            return h(NTag, { type, size: 'small', round: true }, () => r.status)
        },
    },
    {
        title: 'Earlier',
        key: 'earlier',
        render: (r: any) => r.history?.length ? `${r.history.length} earlier` : '—',
    },
    {
        title: 'Actions',
        key: 'actions',
        width: 80,
        render (row: any) {
            // Open in a new tab so reviewers can keep the release view open while triaging
            // (matches the VexProposalsInbox behaviour).
            const href = router.resolve({
                name: 'VexProposalReview',
                params: { orguuid: release.value.org, uuid: row.uuid }
            }).href
            return h(NButton, {
                size: 'small',
                type: 'info',
                title: 'Review proposal (opens in new tab)',
                onClick: () => window.open(href, '_blank', 'noopener')
            }, { default: () => h(NIcon, null, { default: () => h(Eye) }) })
        }
    }
]
// FDAW-175 3.9 (a): the VEX tab's Import VEX opener, for a user who may write finding analyses and edit this release.
const showImportReleaseVexModal: Ref<boolean> = ref(false)
const canImportReleaseVex: ComputedRef<boolean> = computed((): boolean => canWriteFindingAnalysisHere.value && isWritable.value)
async function onReleaseVexImported () {
    await fetchReleaseVexProposals()
    await fetchRelease()
}

async function fetchReleaseVexProposals () {
    if (!release.value?.org || !releaseUuid.value) return
    releaseVexLoading.value = true
    try {
        const r = await graphqlClient.query({
            query: GET_VEX_PROPOSALS_BY_RELEASE,
            variables: { org: release.value.org, release: releaseUuid.value },
            fetchPolicy: 'network-only'
        })
        releaseVexProposals.value = r.data?.getVexStatementProposalsByRelease ?? []
    } catch (e) {
        console.warn('Failed to load VEX proposals for release', e)
    } finally {
        releaseVexLoading.value = false
    }
}

const instances: Ref<any[]> = ref([])
const instanceUriNameMap: Ref<any[]> = ref([])
const releaseInstances: Ref<any[]> = ref([])

const approvalEntries: Ref<any[]> = ref([])

const availableApprovalIds: Ref<any> = ref({})

const approvalMatrixCheckboxes: Ref<any> = ref({})

// Free-form comment per approval-entry row in the approval matrix.
// One comment applies to every pending role change in that row at save
// time — the row is the natural workflow unit (most users only flip one
// role per row at a time; if they need different comments per role, save
// twice). Server sanitises via jsoup Safelist.basic(), caps at 4000 chars.
const approvalRowComments: Ref<Record<string, string>> = ref({})

const givenApprovals: Ref<any> = ref({})

const words: Ref<any> = ref({})
const isComponent: Ref<boolean> = ref(true)
const isHardware: Ref<boolean> = ref(false)
const hbomComponents: Ref<any[]> = ref([])
const hbomLoaded: Ref<boolean> = ref(false)
const bomSubTab: Ref<string> = ref(BomSubTab.SBOM)
// The release the sub-tab was last defaulted for: a refetch of the same release keeps the open sub-tab (SAFE-74 d6).
let bomSubTabReleaseUuid: string | null = null
const hbomFilter = ref('')
const filteredHbom = computed(() => {
    const f = hbomFilter.value.toLowerCase()
    if (!f) return hbomComponents.value
    return hbomComponents.value.filter((c: any) =>
        [c.name, (c.partNumbers || []).join(' '), c.manufacturer, c.boardLocation, c.version]
            .filter(Boolean).join(' ').toLowerCase().includes(f))
})
// List view: choice slots are expandable rows with their options as children.
const hbomChoiceRefs = computed(() => new Set(
    hbomComponents.value.filter((c: any) => c.type === 'component-choice' && c.bomRef).map((c: any) => c.bomRef)))
const hbomTableData = computed(() => {
    if (hbomFilter.value) return filteredHbom.value // flat rows while filtering
    const choiceRefs = hbomChoiceRefs.value
    const isChoiceOption = (c: any) => c.parentRef && choiceRefs.has(c.parentRef)
    return hbomComponents.value
        .filter((c: any) => !isChoiceOption(c))
        .map((c: any) => {
            if (c.type === 'component-choice' && c.bomRef) {
                const children = hbomComponents.value.filter((o: any) => o.parentRef === c.bomRef)
                if (children.length) return { ...c, children }
            }
            return c
        })
})
const hbomColumns = [
    {
        key: 'name', title: 'Component',
        render: (r: any) => r.type === 'component-choice'
            ? h('span', [
                h(NTag, { size: 'small', type: 'info', style: 'margin-right: 6px;' }, { default: () => `choice · ${r.operator || 'XOR'}` }),
                r.name
            ])
            : r.name
    },
    { key: 'version', title: 'Version' },
    { key: 'category', title: 'Category' },
    { key: 'subcategory', title: 'Subcategory' },
    { key: 'partNumbers', title: 'Part #', render: (r: any) => (r.partNumbers || []).join(', ') },
    { key: 'manufacturer', title: 'Manufacturer' },
    { key: 'boardLocation', title: 'Board loc' },
    { key: 'deviceType', title: 'Pkg' },
    { key: 'quantity', title: 'Qty' },
    {
        key: 'info', title: 'Info',
        render: (r: any) => {
            const facts: [string, any][] = [
                ['Type', r.type],
                ['Description', r.description],
                ['BOM ref', r.bomRef],
                ['Parent ref', r.parentRef],
                ['Root', r.isRoot ? 'yes' : null]
            ]
            const known = facts.filter(([, v]) => v !== null && v !== undefined && v !== '')
            if (!known.length) return h('span', { class: 'subtle' }, '—')
            return h(NTooltip, { trigger: 'hover', placement: 'left', style: 'max-width: 440px;' }, {
                trigger: () => h(NIcon, { size: 18, style: 'cursor: pointer; vertical-align: middle; color: #909399;' }, { default: () => h(Info20Regular) }),
                default: () => h('div', known.map(([k, v]) => h('div', { style: 'margin: 2px 0;' }, [h('strong', `${k}: `), String(v)])))
            })
        }
    }
]

// ----- HBOM tree view (board -> parts), built from the flat rows via bom-ref/parentRef -----
const hbomViewMode: Ref<'list' | 'tree'> = ref('list')
const hbomExpandedNodes: Ref<Set<string>> = ref(new Set())
// Group children by their parentRef (a parent's bom-ref).
const hbomChildrenByRef: ComputedRef<Record<string, any[]>> = computed(() => {
    const out: Record<string, any[]> = {}
    for (const c of hbomComponents.value) {
        const p = c.parentRef
        if (p == null) continue
        ;(out[p] = out[p] || []).push(c)
    }
    return out
})
const hbomRefSet: ComputedRef<Set<string>> = computed(() =>
    new Set(hbomComponents.value.map((c: any) => c.bomRef).filter((r: any) => r != null)))
// Roots: explicitly flagged, else nodes with no resolvable parent.
const hbomTreeRoots: ComputedRef<any[]> = computed(() => {
    const declared = hbomComponents.value.filter((c: any) => c.isRoot)
    if (declared.length) return declared
    return hbomComponents.value.filter((c: any) => c.parentRef == null || !hbomRefSet.value.has(c.parentRef))
})
function hbomChildrenOf (node: any): any[] {
    return node.bomRef != null ? (hbomChildrenByRef.value[node.bomRef] || []) : []
}
function handleHbomViewModeChange (mode: 'list' | 'tree') {
    hbomViewMode.value = mode
    if (mode === 'tree' && hbomExpandedNodes.value.size === 0) {
        hbomExpandedNodes.value = new Set(hbomTreeRoots.value.map((r: any) => r.uuid))
    }
}
function toggleHbomNode (uuid: string) {
    const next = new Set(hbomExpandedNodes.value)
    if (next.has(uuid)) next.delete(uuid); else next.add(uuid)
    hbomExpandedNodes.value = next
}
function expandAllHbomNodes () {
    hbomExpandedNodes.value = new Set(hbomComponents.value.map((c: any) => c.uuid))
}
function collapseAllHbomNodes () {
    hbomExpandedNodes.value = new Set()
}
function partyLine (p: any): string {
    const roles = (p.roles || []).join('/').toLowerCase()
    const addr = p.address ? [p.address.city, p.address.region, p.address.country].filter(Boolean).join(', ') : ''
    return `${p.name || '(unnamed)'}${roles ? ` [${roles}]` : ''}${addr ? ` — ${addr}` : ''}`
}
function identifierLines (node: any): string[] {
    const partyName = (ref: string | null) => {
        const p = (node.parties || []).find((pp: any) => pp.bomRef && pp.bomRef === ref)
        return p?.name || null
    }
    const out: string[] = []
    for (const idf of (node.identifiers || [])) {
        const by = partyName(idf.party)
        for (const c of (idf.identities || [])) {
            if (!c?.idValue) continue
            out.push(`${c.idValue}${c.idType ? ` [${String(c.idType).toLowerCase().replace(/_/g, '-')}]` : ''}${by ? ` — by ${by}` : ''}`)
        }
    }
    return out
}
function hbomNodeTooltip (node: any): any {
    const facts: [string, any][] = [
        ['Category', node.category], ['Subcategory', node.subcategory],
        ['Board loc', node.boardLocation], ['Pkg', node.deviceType], ['Qty', node.quantity],
        ['Type', node.type], ['Operator', node.operator], ['Description', node.description]
    ].filter(([, v]) => v !== null && v !== undefined && v !== '') as [string, any][]
    const lines = facts.map(([k, v]) => h('div', { style: 'margin: 2px 0;' }, [h('strong', `${k}: `), String(v)]))
    for (const idLine of identifierLines(node)) {
        lines.push(h('div', { style: 'margin: 2px 0;' }, [h('strong', 'Identity: '), idLine]))
    }
    for (const p of (node.parties || [])) {
        lines.push(h('div', { style: 'margin: 2px 0;' }, [h('strong', 'Party: '), partyLine(p)]))
    }
    return h('div', lines)
}
function renderHbomTreeNode (node: any, ancestors: Set<string>): any {
    // CDX #929 choice slots render as ONE cell: slot facts + options inline,
    // joined by an operator-appropriate separator (| = pick one, + = all, ? = optional).
    if (node.type === 'component-choice') {
        const options = hbomChildrenOf(node)
        const op = (node.operator || 'XOR').toUpperCase()
        const sep = op === 'AND' ? ' + ' : (op === 'OPTIONAL' ? ' ? ' : ' | ')
        const slotFacts = `${node.name || '(choice)'}${node.boardLocation ? ' @ ' + node.boardLocation : ''}${node.quantity ? ' ×' + node.quantity : ''}`
        return h('div', { class: 'sbom-tree-node' }, [
            h('div', { class: 'sbom-tree-self' }, [
                h(NTooltip, { trigger: 'hover', placement: 'right', style: 'max-width: 440px;' }, {
                    trigger: () => h('span', { class: 'sbom-tree-box hbom-choice-box' }, [
                        h(NTag, { size: 'small', type: 'info', style: 'margin-right: 6px;' }, { default: () => op }),
                        `${slotFacts}: `,
                        h('em', {}, options.map((o: any) => o.name).join(sep) || '(no options)')
                    ]),
                    default: () => hbomNodeTooltip(node)
                })
            ])
        ])
    }
    const isCycle = node.bomRef != null && ancestors.has(node.bomRef)
    const children: any[] = isCycle ? [] : hbomChildrenOf(node)
    const expanded = hbomExpandedNodes.value.has(node.uuid)
    const hasChildren = children.length > 0
    const childAncestors = new Set(ancestors)
    if (node.bomRef != null) childAncestors.add(node.bomRef)

    const boxClasses = ['sbom-tree-box']
    if (node.isRoot) boxClasses.push('is-root')
    const label = node.category ? `${node.name || '(unnamed)'} · ${node.category}` : (node.name || '(unnamed)')

    const selfRow = h('div', { class: 'sbom-tree-self' }, [
        h(NTooltip, { trigger: 'hover', placement: 'right', style: 'max-width: 440px;' }, {
            trigger: () => h('span', { class: boxClasses.join(' '), title: 'Hover for details' }, [label]),
            default: () => hbomNodeTooltip(node)
        }),
        h('button', {
            class: ['sbom-tree-expander', hasChildren ? '' : 'is-leaf'].join(' '),
            disabled: !hasChildren,
            onClick: hasChildren ? () => toggleHbomNode(node.uuid) : undefined
        }, !hasChildren ? '·' : (expanded ? '−' : '+'))
    ])

    const childrenList = (expanded && hasChildren) ? h('div', { class: 'sbom-tree-children' },
        children.map((c: any) => h('div', { class: 'sbom-tree-item', key: c.uuid }, [renderHbomTreeNode(c, childAncestors)]))
    ) : null

    return h('div', { class: 'sbom-tree-node' }, [selfRow, childrenList].filter(Boolean))
}
const HbomTreeView = () => h('div', { class: 'sbom-tree-root' },
    hbomTreeRoots.value.map((r: any) => h('div', { class: 'sbom-tree-item is-root-item', key: r.uuid }, [renderHbomTreeNode(r, new Set())]))
)
async function fetchHbomComponents (releaseUuid: string, forceRefresh: boolean = false) {
    if (hbomLoaded.value && !forceRefresh) return
    try {
        const resp: any = await graphqlClient.query({
            query: gql`query hbomComponentsOfRelease($releaseUuid: ID!) { hbomComponentsOfRelease(releaseUuid: $releaseUuid) { uuid bomRef type operator name version description category subcategory partNumbers manufacturer parties { bomRef roles name url address { city region country isoCode } } identifiers { party identities { idType idValue } } boardLocation deviceType quantity parentRef isRoot } }`,
            variables: { releaseUuid }, fetchPolicy: 'no-cache'
        })
        hbomComponents.value = resp.data.hbomComponentsOfRelease || []
        hbomLoaded.value = true
    } catch (e) { /* ignore */ }
}
// Lazy-load whichever BOM sub-tab (SBOM / HBOM / VEX) the user opens; Safety Context loads on mount.
function handleBomSubTabSwitch (subTab: string) {
    if (subTab === BomSubTab.SBOM) {
        loadSbomComponents()
        loadVendoredPanel()
    }
    else if (subTab === BomSubTab.HBOM) fetchHbomComponents(updatedRelease.value.uuid)
    else if (subTab === BomSubTab.VEX) fetchReleaseVexProposals()
}

/**
 * The outer tab set's selection, which only became state when the Support tab needed to send
 * the operator somewhere.
 *
 * Defaults to the first pane, which is what an uncontrolled n-tabs already selected, so the
 * landing tab is unchanged.
 */
const activeTab: Ref<string> = ref('components')

/**
 * The page strip itself (FDAW-362 round 3): naive scrolls a chosen tab into view once, against the strip as it is
 * on that tick, and a deep link (?tab=vex, the package route's Regulatory) lands while the strip is still 0 px wide
 * or still gaining its tabs, labels and scroll buttons. This asks naive again as the strip settles, until a person
 * moves it.
 */
const pageTabsRef: Ref<TabsScrollInst | null> = ref(null)
useTabsActiveInView(pageTabsRef, activeTab)

/**
 * From the Support tab's coverage number to the rows behind it.
 *
 * The gauge reports how much of the release is disclosed; the only thing an operator can DO
 * about a number they do not like is attest components, and those controls live with the list
 * they act on. Without this the tab would state a problem and leave finding the cure as an
 * exercise.
 *
 * handleTabSwitch is invoked explicitly: n-tabs fires update:value for a user click, not for
 * a programmatic one, so the list would otherwise stay unloaded behind a tab that looked open.
 */
async function goToSbomComponents () {
    // ALWAYS the SBOM sub-tab, never HBOM. isHardware is true for a product release that
    // contains any hardware component, and the HBOM pane has no gauge, no attestation filter,
    // no "Attest all shown" and no per-row attest -- all of those are on the SBOM list. Routing
    // a hardware product release there would answer "12 of 300 components are disclosed" with a
    // table that cannot attest anything, which is worse than not offering the link.
    bomSubTab.value = BomSubTab.SBOM
    activeTab.value = BOM_COMPONENTS_TAB
    await handleTabSwitch(BOM_COMPONENTS_TAB)
}
const isLoading: Ref<boolean> = ref(true)
const isProductRelease: Ref<boolean> = ref(false)
const productArtifactsLoaded: Ref<boolean> = ref(false)
const productArtifactsLoading: Ref<boolean> = ref(false)
// The pinned releases of the Underlying Artifacts tab, with their artifacts; kept apart from the release itself.
const underlyingParentReleases: Ref<any[]> = ref([])

// "Part of Products" is fetched lazily — the resolver scans every release
// that lists this one as a parent, which is expensive for components that
// ship across many product releases (the original symptom that prompted
// pulling this out of the main FetchRelease payload).
const inProductsLoaded: Ref<boolean> = ref(false)
const inProductsLoading: Ref<boolean> = ref(false)
const inProductsList: Ref<any[]> = ref([])

async function detectIsProduct (): Promise<boolean> {
    // Check if release is already in store with component type info
    const storeRelease = store.getters.releaseById(releaseUuid.value)
    if (storeRelease && storeRelease.componentDetails && storeRelease.componentDetails.type) {
        return storeRelease.componentDetails.type === 'PRODUCT'
    }
    // Otherwise do a lightweight type-detection query
    const typeData = await store.dispatch('fetchReleaseType', {
        release: releaseUuid.value,
        org: props.orgprop
    })
    return typeData?.componentDetails?.type === 'PRODUCT'
}

async function fetchRelease () {
    let rlzFetchObj: any = {
        release: releaseUuid.value,
        product: isProductRelease.value
    }
    if (props.orgprop) {
        rlzFetchObj.org = props.orgprop
    }
    release.value = await store.dispatch('fetchReleaseById', rlzFetchObj)

    if (release.value) releaseUuid.value = release.value.uuid
    if (false) {
        await store.dispatch('fetchInstances', release.value.orgDetails.uuid)
        instances.value = store.getters.instancesOfOrg(release.value.orgDetails.uuid)
        instanceUriNameMap.value = instances.value.reduce(function (map, inst) {
            map[inst.uuid] = inst.uri
            return map
        }, {})
    }
    updatedRelease.value = deepCopyRelease(release.value)
    if (!updatedRelease.value.type) {
        updatedRelease.value.type = 'REGULAR'
    }
    let deployedOnInstances = updatedRelease.value.deployedOnInstances
    if (deployedOnInstances) {
        releaseInstances.value = Object.keys(deployedOnInstances).reduce(function (r, k) {
            return r.concat(r, deployedOnInstances[k])
        }, [])
    }

    // Reset before the conditional reload so prev/next navigation onto a
    // release without an approval policy doesn't keep the old release's
    // requests or matrix entries (a stale approvalEntries would keep the
    // Request Approvals button visible and fire a doomed mutation).
    // Bump the seq too: if the new release has no policy, no fresh
    // loadApprovalRequests() supersedes an in-flight one, whose late
    // response would otherwise repopulate the old release's requests.
    approvalRequestsLoadSeq++
    approvalRequestsList.value = []
    approvalEntries.value = []
    if (updatedRelease.value.componentDetails.approvalPolicyDetails) {
        loadApprovalRequests()
        givenApprovals.value = computeGivenApprovalsFromRelease()
        approvalEntries.value = updatedRelease.value.componentDetails.approvalPolicyDetails.approvalEntryDetails
        approvalEntries.value.forEach(ae => {
            approvalMatrixCheckboxes.value[ae.uuid] = {}
            ae.approvalRequirements.forEach((ar: any) => {
                // Every role a requirement allows gets a column: a requirement of "any of QA, SEC"
                // must be votable by a SEC holder too.
                resolveApprovalRoles(ar).forEach(role => {
                    availableApprovalIds.value[role.id] = role.displayView
                    let checkBoxValue = 'UNSET'
                    if (givenApprovals.value[ae.uuid] && (givenApprovals.value[ae.uuid][role.id] === 'APPROVED' ||
                        givenApprovals.value[ae.uuid][role.id] === 'DISAPPROVED')) {
                        checkBoxValue = givenApprovals.value[ae.uuid][role.id]
                    }
                    approvalMatrixCheckboxes.value[ae.uuid][role.id] = checkBoxValue
                })
            })
        })
    }

    loadSyntheticArtifacts()
    loadTeaPublication()
    loadRegulatoryPackageKinds()
    loadReleaseOrgNarrative()

    isComponent.value = (updatedRelease.value.componentDetails.type === 'COMPONENT')
    // Backend-computed designation (true for hardware components AND product
    // releases containing at least one hardware component); fall back to the
    // component's own nature when the field is unavailable.
    isHardware.value = updatedRelease.value.hardware != null
        ? !!updatedRelease.value.hardware
        : (updatedRelease.value.componentDetails.nature === 'HARDWARE')
    // Hardware releases default the BOM Components view to the HBOM sub-tab; a refetch of the same release keeps the
    // open sub-tab (an Import VEX, an approval or a status poll must not move the reader off VEX or Safety Context).
    if (bomSubTabReleaseUuid !== updatedRelease.value.uuid) {
        bomSubTab.value = defaultBomSubTab(isHardware.value)
        bomSubTabReleaseUuid = updatedRelease.value.uuid
    }
    if (isHardware.value) fetchHbomComponents(updatedRelease.value.uuid)
    const orgTerminology = myorg.value?.terminology
    const resolvedWords = commonFunctions.resolveWords(isComponent.value, orgTerminology)
    words.value = {
        branchFirstUpper: resolvedWords.branchFirstUpper,
        branchFirstUpperPlural: isComponent.value ? 'Branches' : (resolvedWords.branchFirstUpper + 's'),
        branch: resolvedWords.branch,
        componentFirstUpper: resolvedWords.componentFirstUpper,
        component: resolvedWords.component,
        componentsFirstUpper: resolvedWords.componentsFirstUpper
    }
}

// --- prev/next release navigation -------------------------------------------
// ReleaseView is rendered two ways: a routed full page (/release/show/:uuid),
// and embedded in a modal (:uuidprop) — e.g. the branch/component view's
// ?release= modal, or the instance-revision modal. Navigation always drives
// content off the internal releaseUuid ref + refetch; URL syncing differs by
// mode. The presence of uuidprop is the definitive "I'm embedded" signal.
const isEmbedded = (): boolean => props.uuidprop != null

async function goToRelease (uuid: string) {
    if (!uuid || uuid === releaseUuid.value) return
    releaseUuid.value = uuid
    // A neighbour may be a product or a component release; re-detect so the
    // right query (and its artifact handling) is used, and reset the lazy
    // product-artifacts flag.
    productArtifactsLoaded.value = false
    underlyingParentReleases.value = []
    // Same for the SBOM caches: this component is reused across releases rather than
    // remounted, and loadSbomComponents() early-returns while sbomComponentsLoaded is true,
    // so without this the next release renders the previous one's components. That was
    // merely stale before; now the device-risk summary would state "N outlived by this
    // device" about a device whose SBOM we are not showing.
    // reset() clears items, total, cursor, hasMore and loaded together, and bumps the
    // request fence so a response for the PREVIOUS release cannot land here. Clearing them
    // piecemeal is how the tab label kept showing the old release's count over an empty
    // pane, and how a trailing debounce could re-mark the list loaded with A's rows.
    sbomPaging.reset()
    resetVendoredPanel()
    // The gauge belongs to the release that was showing, and has its own fence for the same
    // reason: a coverage response for the previous release would caption this one with the
    // old disclosure count. Clearing the ref alone only handles the synchronous case.
    sbomCoverageState.reset()
    // The licence block's too: its effective line, override and baseline are the previous
    // release's, and its fence drops a response for that release still in flight.
    releaseLicenseState.reset()
    releaseDisplayedVersionState.reset()
    sbomGraphLoaded.value = false
    sbomGraphByUuid.value = {}
    sbomGraphDirty.value = true
    // The other two lazy caches, which were never reset here. Both of their loaders
    // early-return while their flag is set, so navigating prev/next with "Part of Products" or
    // the HBOM sub-tab open showed the PREVIOUS release's rows and never refreshed -- stale
    // before, and now reachable through the tab reload below, which would otherwise call a
    // loader that quietly does nothing. Reset beside the caches that already were.
    inProductsLoaded.value = false
    hbomLoaded.value = false
    isLoading.value = true
    loadingBar.start()
    try {
        isProductRelease.value = await detectIsProduct()
        await fetchRelease()
        seedDeviceWindow()
        seedReleaseNarrative()
        void releaseLicenseState.load(updatedRelease.value.uuid, updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid)
        void releaseDisplayedVersionState.load(updatedRelease.value.uuid, updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid)
        await fetchReleaseKeys()
    } finally {
        isLoading.value = false
        loadingBar.finish()
    }
    if (isEmbedded()) {
        // Embedded modal: the parent owns the URL (the branch view tracks the
        // ?release= param via history.replaceState, which Vue Router doesn't
        // see), so delegate URL/selection syncing to it rather than navigating.
        //
        // THE TAB SET IS CONTROLLED NOW, and THIS is the path where it can strand, because the
        // component PERSISTS across the release change. Nothing fires update:value on a
        // programmatic release change, so a tab whose data loads lazily on switch -- Support's
        // coverage gauge, the BOM lists -- would sit on an empty pane indefinitely. Re-drive it
        // by hand.
        //
        // The product-gated Support pane is guarded first: holding a value with no matching pane
        // renders as a blank tab strip rather than falling back to anything. That is not
        // reachable today, because this modal navigates within ONE branch and so cannot cross
        // from a product release to a component one -- it is here because the cost is one
        // comparison and the failure is a blank page.
        if (activeTab.value === 'support' && !isProductRelease.value) {
            activeTab.value = 'components'
        } else {
            await handleTabSwitch(activeTab.value)
        }
        emit('navigate', uuid)
    } else {
        // Routed full page: keep the path param in sync (deep link + back button).
        //
        // NO TAB WORK ON THIS PATH, deliberately. The router-view is keyed on $route.path
        // (LeftNavBar.vue) and the uuid is IN that path, so this push REMOUNTS the component:
        // activeTab returns to its default and onMounted re-runs the whole load. Re-driving the
        // tab here is discarded, and depending on which tab was open it is not free either --
        // from BOM Components, or from Support on a product release, handleTabSwitch fires the
        // paged SBOM or coverage queries for the new release immediately before the teardown
        // that throws them away. From the default Components tab it is merely a no-op.
        //
        // The rest of this function is ALSO discarded by that remount, so a full-page chevron
        // click still fetches the release twice. Early-returning to just the push would fix
        // that, but it is a wider change than moving one block and belongs on its own.
        router.push({ name: 'ReleaseView', params: { uuid } })
    }
}

// External id changes (browser back/forward on the full page, or a parent
// updating :uuidprop) drive the same refetch. The uuid guard in goToRelease
// prevents the self-triggered update from looping.
watch(() => route.params.uuid, (newUuid) => {
    if (!isEmbedded() && newUuid && newUuid.toString() !== releaseUuid.value) {
        goToRelease(newUuid.toString())
    }
})
watch(() => props.uuidprop, (newUuid) => {
    if (newUuid && newUuid !== releaseUuid.value) {
        goToRelease(newUuid)
    }
})

// BOM EXPORT

// Media type for SBOM export
const selectedSbomMediaType = ref('JSON')
/**
 * Both addendum encodings, as one condition.
 *
 * The addendum is a different DOCUMENT that happens to share this modal, so the BOM-shaping
 * options do not apply to either encoding of it. Asking the question once means adding a
 * third encoding later cannot leave one control wired to the old two-value test.
 */
const isAddendumExport: ComputedRef<boolean> = computed((): boolean =>
    selectedSbomMediaType.value === 'FDA_ADDENDUM' || selectedSbomMediaType.value === 'FDA_ADDENDUM_PDF')

/**
 * Whether the release on screen can carry a device support statement.
 *
 * Read from the release already in hand, so the modal says so BEFORE an export attempt walks
 * the whole component list only to refuse. The renderer still refuses independently -- this
 * is a courtesy, not the guard.
 */
const isProductReleaseForStatement: ComputedRef<boolean> = computed((): boolean =>
    updatedRelease.value?.componentDetails?.type === 'PRODUCT')

/**
 * The support documents this release can actually produce, in modal order.
 *
 * The rule itself lives in utils/exportFormatSelection so it can be RUN. Nothing in the unit
 * suite mounts this component, so a rule kept inline here is only ever asserted by scanning
 * this file's source -- which passes on a comment and on an inverted condition alike.
 */
const supportExportFormats: ComputedRef<SupportExportFormat[]> = computed(
    (): SupportExportFormat[] => supportExportFormatsFor(isProductReleaseForStatement.value))

/**
 * The export dialog's support switch, run in utils/useExportSupportSwitch: whether it moves,
 * which hint sits under it, and the coverage load when the dialog opens before anything asked.
 *
 * The RELEASE organization decides, through sbomComponentSupportCoverage(orgUuid, releaseUuid)
 * .supportExportState -- the predicate the server gates the export with, for this release --
 * never the organization selected in the header (SCORE-21 round 2 ADR-11, after run 1 T-1:
 * a release of another organization showed "off" over a file that carried the disclosure).
 * Getters, because sbomCoverageState is set up further down.
 */
const exportSupportSwitch = useExportSupportSwitch({
    supported: (): boolean => orgSupportInjectionSupported.value,
    coverage: () => sbomCoverage.value,
    loading: (): boolean => sbomCoverageLoading.value,
    load: (): Promise<void> => loadSbomCoverage()
})

/**
 * Whether the switch can be moved: the server offers the option and the release organization's
 * export state (exportSupportSwitch.exportState: ENABLED, DISABLED, or UNKNOWN for no coverage
 * yet, a failed request or the retired PARTIAL) is ENABLED. Gates the switch's :disabled and,
 * through supportMetadataArg, whether its value is sent at all (null otherwise). It is
 * deliberately NOT the switch's default value -- see openExportModal.
 */
const orgSupportInjectionEnabled: ComputedRef<boolean> = exportSupportSwitch.offered

/** The one hint under the switch: off, checking, could not determine, or none. */
const exportSupportHint: ComputedRef<string | null> = exportSupportSwitch.hint

/**
 * Whether this BACKEND declares the setting at all -- the third state, which the store already
 * models and which "enabled vs disabled" cannot express.
 *
 * On a CE mirror inside the sync-lag window there is no such setting, and OrgSettings hides
 * the whole support-disclosure block for exactly that reason. Folding it in here means the
 * export switch is withheld on such a backend too, rather than offering a control whose
 * argument that server would reject.
 */
const orgSupportInjectionSupported: ComputedRef<boolean> = computed((): boolean =>
    store.state.supportInjectionSupported !== false)

/**
 * Per-export metadata flags. Defaults are applied when the dialog OPENS, not once at setup:
 * the organization arrives asynchronously, and a default computed before it landed would
 * report "off, and your org has it disabled" on an org that has it enabled.
 */
const includeSupportMetadata: Ref<boolean> = ref(false)
const includeInternalMetadata: Ref<boolean> = ref(false)

/** This server rejected the metadata arguments, so stop sending them. See exportReleaseSbom. */
const exportMetadataArgsUnsupported: Ref<boolean> = ref(false)

/**
 * "Leave out file components" (SCORE-11): the switch, its availability on this server, the export
 * document it sends and its refusal latch, in utils/useFileComponentsSwitch so a test can run them.
 */
const fileComponentsSwitch = useFileComponentsSwitch(exportMetadataArgsUnsupported)
const { excludeFileComponents, exportFileSwitchAvailable, excludeFileComponentsRequested } = fileComponentsSwitch

/**
 * "Include components classified Dev" (FDAW-280 3.7): the switch, its availability on this server
 * and its refusal latch, in utils/useDevClassifiedSwitch so a test can run them.
 */
const devClassifiedSwitch = useDevClassifiedSwitch(exportMetadataArgsUnsupported)
const { includeDevClassified, exportDevSwitchAvailable, includeDevClassifiedRequested } = devClassifiedSwitch

/**
 * Whether the two metadata options can change the file the operator is about to get.
 *
 * They are still SENT and still validated for CSV and EXCEL, but rebom renders those two from a
 * fixed column list with no properties and no metadata, so neither switch has anything to add
 * or remove. Saying that beside the switches is the alternative to leaving live-looking controls
 * over a file they do not move.
 *
 * <p>The validation that goes with them is now an API-only path: this form cannot ask for a
 * disclosure the organization has disabled, because the switch is disabled unless the release's
 * organization answers ENABLED and supportMetadataArg then sends null rather than true. A
 * script still can, and is still refused.
 *
 * <p>Named for the two options COLLECTIVELY and worded the same way, because how many of them
 * render is not fixed -- see the support switch's v-if.
 */
const metadataFlagsInertForFormat: ComputedRef<boolean> = computed((): boolean =>
    selectedSbomMediaType.value === 'CSV' || selectedSbomMediaType.value === 'EXCEL')

function openExportModal () {
    // BOTH default OFF (operator decision 2026-09-22). The organization setting says the
    // disclosure is ALLOWED, not that every download wants it -- so each export opts in
    // rather than opting out. Deliberately NOT seeded from the org setting: a switch showing
    // OFF over a file that carries the attestations anyway would be the worst of both.
    includeSupportMetadata.value = false
    includeInternalMetadata.value = false
    fileComponentsSwitch.reset()
    devClassifiedSwitch.reset()
    // A reopened dialog starts without a score: the last one may be of other options.
    releaseSbomScore.reset()
    // Nor a signing line: it describes a file this dialog exported, and none is exported yet.
    lastExportSigning.value = null
    // The switch follows the release organization's export state; ask for it now when neither
    // the SBOM list nor the Support tab has yet. Not awaited: the dialog opens in the checking
    // state and flips when the answer lands.
    exportSupportSwitch.loadIfUnknown()
    showExportSBOMModal.value = true
}

/**
 * The Device Support Statement cannot be produced from this release, and we already SAY so in
 * the panel above the button.
 *
 * Leaving Export enabled under that text invited the operator to click it and then answered
 * with a modal repeating what the panel had just told them. A refusal that is knowable before
 * the click belongs on the control, not in a dialog after it. Reported from the operator
 * walkthrough, board t20260909-061338-23148 step 6d.
 *
 * ONLY the PRODUCT gate, deliberately. The other refusals inside
 * exportDeviceSupportStatement -- an unresolvable org, a failed collect, an unauthored prose
 * slot -- are not knowable until the data is fetched, so those keep their modal. Disabling the
 * button for a reason we have not checked yet would be a worse lie than the redundant dialog.
 */
const statementBlockedHere: ComputedRef<boolean> = computed((): boolean =>
    selectedSbomMediaType.value === 'DEVICE_STATEMENT' && !isProductReleaseForStatement.value)

//getAggregatedChangelog
const showExportSBOMModal: Ref<boolean> = ref(false)

const rebomTypes: ComputedRef<any[]> = computed((): any[] => {
    let types: any[] = []
    // if(updatedRelease.value.sourceCodeEntryDetails && updatedRelease.value.sourceCodeEntryDetails.artifacts && updatedRelease.value.sourceCodeEntryDetails.artifacts.length){
    //     types.push(...updatedRelease.value.sourceCodeEntryDetails.artifacts.map((art: any) => art.internalBom.belongsTo))
    // }
    // if(updatedRelease.value.artifactDetails && updatedRelease.value.artifactDetails.length){
    //     types.push(...updatedRelease.value.artifactDetails.flatMap((art: any) => art.internalBom.belongsTo)) )
    // }
    // if(types && types.length){
    //     types = types.filter((type: string) => type)
    //     types =  [...new Set(types)]
    //     types = types.map((t: string) => { return {key: t.charAt(0).toUpperCase() + t.slice(1).toLowerCase(), value: t.toUpperCase() }})
    // }
    types.push(
        {key: 'All', value: ''},
        {key: 'DELIVERABLE', value: 'DELIVERABLE'},
        {key: 'RELEASE', value: 'RELEASE'},
        {key: 'SCE', value: 'SCE'}
    )
    return types
})
const exportBomType: Ref<ExportBomType> = ref('SBOM')

/**
 * Keep the format selection VALID FOR THE SELECTED TYPE.
 *
 * Both radio groups write selectedSbomMediaType -- one ref, because the Export button is one
 * handler and routing on the media type is what decides which document gets built. Without
 * this, picking Support and then going back to SBOM leaves 'FDA_ADDENDUM' selected under a
 * radio group that does not offer it: naive-ui renders no selection, and Export fires the
 * addendum while the form on screen says CycloneDX. The reset is on the TYPE change rather
 * than on the button, so the form never displays a pair it would not send.
 *
 * BELOW the ref it watches, and that is load-bearing rather than tidy: watch() evaluates a
 * bare-ref source EAGERLY, so declaring this above `exportBomType` throws
 * "Cannot access 'exportBomType' before initialization" during setup and the WHOLE release
 * page fails to render -- every tab, not just the modal. It shipped that way for one commit;
 * vite build, 748 unit tests and eslint were all green, because none of them mounts the
 * component. The file's other bare-ref watches already sit after their refs
 * (`watch(vdrSnapshotType, ...)` below); the two that precede their source use the getter
 * form instead.
 */
watch(exportBomType, (bomType: string): void => {
    selectedSbomMediaType.value = mediaTypeForBomType(
        bomType, selectedSbomMediaType.value, isProductReleaseForStatement.value)
})

const selectedRebomType: Ref<string> = ref('')
const tldOnly: Ref<boolean> = ref(false)
const ignoreDev: Ref<boolean> = ref(false)
const vdrIncludeSuppressed: Ref<boolean> = ref(false)
const vdrSnapshotType: Ref<string> = ref('NONE')
const vdrCutoffDate: Ref<number | null> = ref(null)
const vdrTargetLifecycle: Ref<string | null> = ref(null)
const vdrTargetApproval: Ref<string | null> = ref(null)
const vdrFirstScannedDate = computed<string | null>(() => {
    if (updatedRelease.value?.metrics?.firstScanned) return updatedRelease.value.metrics.firstScanned
    if (updatedRelease.value?.metrics?.lastScanned && updatedRelease.value?.createdDate) {
        const fallback = new Date(new Date(updatedRelease.value.createdDate).getTime() + 6 * 3600 * 1000)
        return (fallback > new Date() ? new Date() : fallback).toISOString()
    }
    return null
})
const vdrExportFormat: Ref<string> = ref('JSON')
const vdrPdfExportPending: Ref<boolean> = ref(false)
const vdrIncludeToolAttribution: Ref<boolean> = ref(true)
// VEX: whether to include IN_TRIAGE + analysis-less statements. Default OFF per CISA guidance.
const vexIncludeInTriage: Ref<boolean> = ref(false)
// VEX: output format. 'CDX' → releaseCdxVexExport* (CycloneDX 1.6 VEX JSON), 'OPENVEX' → releaseOpenVexExport* (OpenVEX 0.2.0 JSON).
const vexFormat: Ref<string> = ref('CDX')
const selectedBomStructureType: Ref<string> = ref('FLAT')
const filterCoverageType: Ref<boolean> = ref(false)

// Watch for snapshot type changes and clear other inputs
watch(vdrSnapshotType, (newType) => {
    if (newType === 'NONE') {
        vdrCutoffDate.value = null
        vdrTargetLifecycle.value = null
        vdrTargetApproval.value = null
    } else if (newType === 'DATE') {
        vdrTargetLifecycle.value = null
        vdrTargetApproval.value = null
    } else if (newType === 'LIFECYCLE') {
        vdrCutoffDate.value = null
        vdrTargetApproval.value = null
    } else if (newType === 'APPROVAL') {
        vdrCutoffDate.value = null
        vdrTargetLifecycle.value = null
    } else if (newType === 'FIRST_SCANNED') {
        vdrCutoffDate.value = null
        vdrTargetLifecycle.value = null
        vdrTargetApproval.value = null
    }
})
const excludeDev: Ref<boolean> = ref(true)
const excludeTest: Ref<boolean> = ref(true)
const excludeBuildTime: Ref<boolean> = ref(true)
const hasCoverageTypeTaggedArtifacts: ComputedRef<boolean> = computed((): boolean => {
    const hasDirect = artifacts.value.some((a: any) => a.tags && a.tags.some((t: any) => t.key === 'COVERAGE_TYPE'))
    const hasUnderlying = underlyingReleaseArtifacts.value.some((a: any) => a.tags && a.tags.some((t: any) => t.key === 'COVERAGE_TYPE'))
    return hasDirect || hasUnderlying
})
const computedExcludeCoverageTypes: ComputedRef<string[]> = computed((): string[] => {
    if (!filterCoverageType.value) return []
    const phases: string[] = []
    if (excludeDev.value) phases.push('DEV')
    if (excludeTest.value) phases.push('TEST')
    if (excludeBuildTime.value) phases.push('BUILD_TIME')
    return phases
})
const bomExportQuery: ComputedRef<string> = computed((): string => {
    let queryOptions = '?tldOnly=false'
    if(tldOnly.value){
        queryOptions = '?tldOnly=true'
    }
    if(selectedBomStructureType.value !== ''){
        queryOptions = queryOptions + '&' + 'structure=' +  selectedBomStructureType.value
    }
    if(selectedRebomType.value !== ''){
        queryOptions = queryOptions + '&' + 'bomType=' +  selectedRebomType.value
    }
    return queryOptions
})
// const tldOnly = [
//     { key: 'TLD Only', value: true },
//     { key: 'Exhaustive', value: false }
// ]
const bomStructureTypes = [
    { key: 'Hierarchical', value: 'HIERARCHICAL' },
    { key: 'Flat', value: 'FLAT' }
]

const exportSbomWithConfig = async function() {

} 

const showEditIdentifiersModal: Ref<boolean> = ref(false)
const onCreateIdentifier = () => {
    return {
        idType: '',
        idValue: ''
    }
}

const openEditIdentifiersModal = () => {
    // Initialize identifiers array if it doesn't exist
    if (!updatedRelease.value.identifiers) {
        updatedRelease.value.identifiers = []
    }
    showEditIdentifiersModal.value = true
}

const saveIdentifiers = async () => {
    try {
        await save()
        showEditIdentifiersModal.value = false
        notify('success', 'Saved', 'Release identifiers updated successfully.')
    } catch (error: any) {
        console.error('Error saving identifiers:', error)
        notify('error', 'Error', 'Failed to save release identifiers.')
    }
}

const cancelIdentifierEdit = () => {
    // Restore original identifiers from server data
    updatedRelease.value.identifiers = JSON.parse(JSON.stringify(release.value.identifiers || []))
    showEditIdentifiersModal.value = false
}

function deepCopyRelease (rlz: any) {
    return JSON.parse(JSON.stringify(rlz))
}

function tranformReleaseTimingVisData(timingData: any) {
    return timingData.filter((data: any) => data.event !== 'DEPLOYED' && data.duration > 0)
}
function tranformDeployTimingVisData(timingData: any) {
    return timingData.filter((data: any) => data.event === 'DEPLOYED' && data.duration > 0).map((data: any) => {
        data.instanceName = instanceUriNameMap.value[data.instanceUuid]
        return data
    })
}
const releaseTimingData: Ref<any> =   ref({
    $schema: 'https://vega.github.io/schema/vega-lite/v5.json',
    background: '#f7f7f7',
    title: 'Duration of Release Phases',
    data: {
        values: []
    },
    mark: {
        type: 'bar',
        tooltip: true
    },
    transform: [
        { 'calculate': 'datum.duration/60', 'as': 'duration_minutes' }
    ],
    encoding: {
        y: {
            field: 'event',
            type: 'nominal',
            axis: {
                title: 'Build Stage'
            }
        },
        x: {
            field: 'duration_minutes',
            type: 'quantitative',
            axis: {
                title: 'Duration, minutes'
            }
        }
    }
})
const deployTimingData: Ref<any> = ref({
    $schema: 'https://vega.github.io/schema/vega-lite/v5.json',
    background: '#f7f7f7',
    title: 'Duration of Deployments',
    data: {
        values: []
    },
    mark: {
        type: 'bar',
        tooltip: true
    },
    transform: [
        { 'calculate': 'datum.duration/60', 'as': 'duration_minutes' }
    ],
    encoding: {
        y: {
            field: 'instanceName',
            type: 'nominal',
            axis: {
                title: 'Instance'
            }
        },
        x: {
            field: 'duration_minutes',
            type: 'quantitative',
            axis: {
                title: 'Duration, minutes'
            }
        },
        color: {
            field: 'environment',
            type: 'nominal'
        }
    }
})

function requestApproval(type: string) {
    // axios.get('/api/manual/v1/release/requestApproval/' + releaseUuid.value + '/' + type).then(response => {
    //     if (response.data) {
    //         notify('success', 'Approval Requested', 'Approval Requested for the type: ' + type)
    //     }
    // })
}

async function triggerApproval() {
    approvalPending.value = true
    const approvals = computeApprovals()
    if (approvals.length) {
        approve(approvals)
    } else {
        approvalPending.value = false
    }
}

function resetApprovals() {
    // Restore givenApprovals from original release data (clears admin overrides)
    givenApprovals.value = computeGivenApprovalsFromRelease()

    // Reset all approval checkboxes based on givenApprovals
    Object.keys(approvalMatrixCheckboxes.value).forEach((entryId: string) => {
        Object.keys(approvalMatrixCheckboxes.value[entryId]).forEach((roleId: string) => {
            let checkBoxValue = 'UNSET'
            if (givenApprovals.value[entryId] && (givenApprovals.value[entryId][roleId] === 'APPROVED' ||
                givenApprovals.value[entryId][roleId] === 'DISAPPROVED')) {
                checkBoxValue = givenApprovals.value[entryId][roleId]
            }
            approvalMatrixCheckboxes.value[entryId][roleId] = checkBoxValue
        })
    })
    approvalRowComments.value = {}
}

type WhoUpdated = {
    createdType: string;
    lastUpdatedBy: string;
}

type ApprovalInput = {
    approvalEntry: string;
    approvalRoleId: string;
    state: string;
    comment?: string;
}

type ApprovalEvent = {
    approvalEntry: string;
    approvalRoleId: string;
    state: string;
    date: string;
    comment?: string;
    wu: WhoUpdated;
}

// This user's own saved votes. Other people's votes do not fill or lock a cell: a requirement of two
// approvals needs a second person to vote on the same role -- they are shown as a count instead.
function computeGivenApprovalsFromRelease () {
    const approvalEvents: ApprovalEvent[] = updatedRelease.value?.approvalEvents || []
    return myVotes(approvalEvents, myUser?.uuid)
}

const othersApprovalVotes = computed(() => othersVoteCounts(updatedRelease.value?.approvalEvents || [], myUser?.uuid))

// The role ids of each requirement, per entry: one vote per person per requirement.
const entryRequirementRoles = computed((): Record<string, string[][]> => {
    const out: Record<string, string[][]> = {}
    for (const ae of approvalEntries.value || []) {
        out[ae.uuid] = (ae.approvalRequirements || []).map((ar: any) => resolveApprovalRoles(ar).map(r => r.id))
    }
    return out
})

const hasApprovalChanges: ComputedRef<boolean> = computed((): boolean => {
    let hasChanges = false
    Object.keys(approvalMatrixCheckboxes.value).forEach((entryId: string) => {
        Object.keys(approvalMatrixCheckboxes.value[entryId]).forEach((roleId: string) => {
            const checkboxValue = approvalMatrixCheckboxes.value[entryId][roleId]
            const givenValue = givenApprovals.value[entryId]?.[roleId]
            if (checkboxValue !== 'UNSET' && !givenValue || checkboxValue === 'UNSET' && givenValue) {
                hasChanges = true
            }
        })
    })
    return hasChanges
})

function computeApprovals () : ApprovalInput[] {
    const approvals: ApprovalInput[] = []
    Object.keys(approvalMatrixCheckboxes.value).forEach((x: any) => {
        Object.keys(approvalMatrixCheckboxes.value[x]).forEach(y => {
            if (approvalMatrixCheckboxes.value[x][y] !== 'UNSET' && (!givenApprovals.value[x] || !givenApprovals.value[x][y])) {
                const rowComment = approvalRowComments.value[x]?.trim()
                const approvalInput: ApprovalInput = {
                    approvalEntry: x,
                    approvalRoleId: y,
                    state: approvalMatrixCheckboxes.value[x][y],
                    ...(rowComment ? { comment: rowComment } : {})
                }
                approvals.push(approvalInput)
            }
        })
    })
    return approvals
}

/**
 * Identity of the guard refusals already on a release, taken before an action.
 *
 * A GUARD event records an automated promotion a guard withheld, and it stays on the release. So
 * "the newest GUARD event" is not the same as "something was withheld just now": an approval that
 * fires nothing today, on a release withheld last week, would otherwise report last week's message
 * as if it had just happened. The backend deduplicates these on trigger and message, so that pair
 * is their identity.
 */
function guardKeys (rel: any): Set<string> {
    return new Set(((rel?.updateEvents || []) as any[])
        .filter(e => e.rus === 'GUARD' && e.message)
        .map(e => `${e.objectId}|${e.message}`))
}

/**
 * The refusal this action produced, if it produced one.
 *
 * Only events absent before the call count. One consequence worth knowing: because the backend
 * records a given refusal once, a second approval refused for the identical reason adds no event
 * and so reports nothing here -- quiet, rather than wrong, and the refusal is still on the release
 * for anyone reading its history.
 */
function newGuardNote (before: Set<string>, rel: any): string | null {
    const fresh = ((rel?.updateEvents || []) as any[])
        .filter(e => e.rus === 'GUARD' && e.message && !before.has(`${e.objectId}|${e.message}`))
    if (!fresh.length) return null
    return [...fresh].sort((a: any, b: any) =>
        new Date(b.date || 0).getTime() - new Date(a.date || 0).getTime())[0]?.message || null
}

async function approve(approvals: ApprovalInput[]) {
    const approvalProps = {
        release: updatedRelease.value.uuid,
        approvals
    }
    const guardsBefore = guardKeys(updatedRelease.value)
    store.dispatch('approveRelease', approvalProps).then(response => {
        approvalRowComments.value = {}
        fetchRelease()
        // An approval can be the thing that fires a promotion rule, and a guard can withhold that
        // promotion. The approval itself still stands, so this is not an error -- but saying only
        // "Approvals Saved" to somebody who expected the release to move is how "I approved it and
        // nothing happened" starts. The backend records the refusal on the release before the
        // mutation returns, so it is already in the response.
        const withheld = newGuardNote(guardsBefore, response?.data?.approveReleaseManual)
        if (withheld) {
            notify('warning', 'Approved, but promotion withheld', withheld, 0)
        } else {
            notify('success', 'Saved', 'Approvals Saved.')
        }
    }).catch(error => {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(error.message), icon: 'error' })
        emit('closeRelease')
    }).finally(() => {
        approvalPending.value = false
    })
}

/**
 * Who sees the Re-evaluate button.
 *
 * Writers, and anyone with an approval role on this release -- which is the case it exists for:
 * they approved, a guard withheld the promotion, and they may not hold the permission to move the
 * release by hand. Pro only, because guards are what create the situation. The backend makes the
 * same decision; this only keeps the button out of the way of people it would refuse.
 */
const canReevaluate: ComputedRef<boolean> = computed((): boolean => {
    if (!myUser?.installationType || myUser.installationType === 'OSS') return false
    if (isWritable.value) return true
    const org = updatedRelease.value?.org
    const component = updatedRelease.value?.component
    const releaseUuid = updatedRelease.value?.uuid
    const perms = myUser?.permissions?.permissions || []
    // Mirrors the backend rule closely enough to keep the button out of the way of people it would
    // refuse. PERSPECTIVE scope is treated as possibly covering: membership cannot be resolved
    // here, and the backend is the one that decides -- showing a button to somebody who turns out
    // not to qualify is a worse failure than the reverse only if the server would not tell them.
    return perms.some((p: any) => p.org === org && (
        (p.type === 'ADMIN' && p.scope === 'ORGANIZATION')
        || ((p.approvals?.length || 0) > 0
            && (p.scope === 'ORGANIZATION' || p.scope === 'PERSPECTIVE'
                || p.object === component || p.object === releaseUuid))))
})

const reevaluatePending: Ref<boolean> = ref(false)

async function reevaluateTriggers () {
    reevaluatePending.value = true
    try {
        const before = updatedRelease.value?.lifecycle
        const guardsBefore = guardKeys(updatedRelease.value)
        const after = await store.dispatch('reevaluateReleaseTriggers', updatedRelease.value.uuid)
        await fetchRelease()
        const withheld = newGuardNote(guardsBefore, after)
        if (after?.lifecycle && after.lifecycle !== before) {
            notify('success', 'Re-evaluated', `Lifecycle moved to ${lifecycleLabel(after.lifecycle)}.`)
        } else if (withheld) {
            notify('warning', 'Still withheld', withheld, 0)
        } else {
            notify('info', 'Re-evaluated', 'Nothing changed for this release.')
        }
    } catch (error: any) {
        notify('error', 'Error', commonFunctions.extractGraphQLErrorMessage(error))
    } finally {
        reevaluatePending.value = false
    }
}

const requestApprovalsPending: Ref<boolean> = ref(false)
const approvalRequestsList: Ref<any[]> = ref([])

const openApprovalRequests: ComputedRef<any[]> = computed((): any[] =>
    approvalRequestsList.value.filter((r: any) => !r.resolvedAt))

// Approval requests are a Pro-only schema surface (absent from the OSS
// schema), so they ride a separate gated query instead of the shared
// release fragments. Fire-and-forget from fetchRelease — the matrix
// renders without it.
let approvalRequestsLoadSeq = 0
async function loadApprovalRequests () {
    if (!myUser?.installationType || myUser.installationType === 'OSS') return
    const seq = ++approvalRequestsLoadSeq
    try {
        const response = await graphqlClient.query({
            query: graphqlQueries.ReleaseApprovalRequestsGql,
            variables: { releaseID: releaseUuid.value, orgID: props.orgprop },
            fetchPolicy: 'no-cache'
        })
        // Drop out-of-order responses (prev/next navigation mid-flight, or a
        // post-mutation refresh overtaking the fetchRelease-triggered load).
        if (seq !== approvalRequestsLoadSeq) return
        approvalRequestsList.value = response.data?.release?.approvalRequests || []
        // requestedBy renders through resolveUserById, which needs the org's
        // users — normally only loaded on History-tab switch.
        if (approvalRequestsList.value.length && !users.value.length) loadUsers()
    } catch (e) {
        console.warn('Failed to load approval requests for release', e)
    }
}

// Generated artifacts (TEA-4) are a Pro-only schema surface too: the CE backend has no
// Release.syntheticArtifactDetails (the 2026-10 TEA work ships no CE backend sync), so they ride
// their own gated query, like the approval requests above. Fire-and-forget from fetchRelease; a
// refresh of the same release keeps the rows until the answer replaces them.
const syntheticArtifactDetails: Ref<any[]> = ref([])
const syntheticArtifactsRelease: Ref<string> = ref('')
let syntheticArtifactsLoadSeq = 0
async function loadSyntheticArtifacts () {
    const seq = ++syntheticArtifactsLoadSeq
    const forRelease = releaseUuid.value
    if (syntheticArtifactsRelease.value !== forRelease) {
        syntheticArtifactDetails.value = []
        syntheticArtifactsRelease.value = forRelease
    }
    if (!syntheticArtifactsAvailable(myUser?.installationType)) return
    try {
        const response = await graphqlClient.query({
            query: graphqlQueries.ReleaseSyntheticArtifactsGql,
            variables: { releaseID: forRelease, orgID: props.orgprop },
            fetchPolicy: 'no-cache'
        })
        // Drop out-of-order responses (prev/next navigation mid-flight).
        if (seq !== syntheticArtifactsLoadSeq) return
        syntheticArtifactDetails.value = response.data?.release?.syntheticArtifactDetails || []
    } catch (e) {
        console.warn('Failed to load generated artifacts for release', e)
    }
}

// The release's publication on TEA (TEA-5): it rides its own query, gated on teaProfilesAvailable
// (every edition since the SCORE-72 CE sync), fire-and-forget from fetchRelease with a sequence
// counter, and reloaded after every publish, re-publish and hide. Release.teaPublication is never
// selected by the shared release fragments.
const teaView: Ref<any | null> = ref(null)
// FDAW-80: the published revisions TEA withdrew, read by a document of its own after the view.
const teaWithdrawn: Ref<TeaWithdrawnState> = ref({ withdrawn: null, failed: false })
const teaWithdrawnLine: ComputedRef<string | null> = computed(() => teaWithdrawnNotice(teaView.value?.collections, teaWithdrawn.value.withdrawn))
const teaViewRelease: Ref<string> = ref('')
let teaViewLoadSeq = 0
async function loadTeaPublication () {
    const seq = ++teaViewLoadSeq
    const forRelease = releaseUuid.value
    if (teaViewRelease.value !== forRelease) {
        teaView.value = null
        teaWithdrawn.value = { withdrawn: null, failed: false }
        teaViewRelease.value = forRelease
    }
    if (!teaProfilesAvailable(myUser?.installationType)) return
    try {
        const resp = await graphqlClient.query({
            query: graphqlQueries.ReleaseTeaPublicationViewGql,
            variables: { release: forRelease },
            fetchPolicy: 'network-only'
        })
        // Drop out-of-order responses (prev/next navigation mid-flight).
        if (seq !== teaViewLoadSeq) return
        teaView.value = resp.data?.releaseTeaPublicationView ?? null
        teaWithdrawn.value = { withdrawn: null, failed: false }
        if (teaView.value?.publication) {
            const state = await loadTeaWithdrawn(graphqlClient, forRelease)
            if (seq === teaViewLoadSeq) teaWithdrawn.value = state
        }
    } catch (e) {
        console.warn('Failed to load the TEA publication of release', e)
    }
}

// The regulatory package kinds the release offers (TEA-30): Pro-only like the submissions, so its
// own read behind submissionsAvailable, never the shared release fragments; the same fire-and-forget
// shape and sequence counter as loadTeaPublication. Empty hides the Regulatory submissions block.
const regulatoryPackageKinds: Ref<string[]> = ref([])
/** FDAW-164 3.11: the release's FDA premarket (preview) switch, from the same read; all false until loaded. */
const fdaSwitch: Ref<FdaPremarketSwitchState> = ref({ ...FDA_PREMARKET_SWITCH_OFF })
const regulatoryKindsRelease: Ref<string> = ref('')
let regulatoryKindsLoadSeq = 0
async function loadRegulatoryPackageKinds () {
    const seq = ++regulatoryKindsLoadSeq
    const forRelease = releaseUuid.value
    if (regulatoryKindsRelease.value !== forRelease) {
        regulatoryPackageKinds.value = []
        fdaSwitch.value = { ...FDA_PREMARKET_SWITCH_OFF }
        regulatoryKindsRelease.value = forRelease
    }
    if (!submissionsAvailable(myUser?.installationType)) return
    try {
        const response = await graphqlClient.query({
            query: submissionQueries.ReleaseRegulatoryPackageKindsGql,
            variables: { releaseID: forRelease, orgID: props.orgprop },
            fetchPolicy: 'no-cache'
        })
        if (seq !== regulatoryKindsLoadSeq) return
        regulatoryPackageKinds.value = response.data?.release?.regulatoryPackageKinds ?? []
        fdaSwitch.value = fdaPremarketSwitchOf(response.data?.release?.fdaPremarketSwitch)
    } catch (e) {
        console.warn('Failed to load the regulatory package kinds of release', e)
    }
}

const teaBanner: ComputedRef<string | null> = computed(() => teaPublicationBanner(teaView.value))
const teaConcealedLine: ComputedRef<string | null> = computed(() => teaConcealedText(teaView.value?.publication,
    updatedRelease.value?.lifecycle))
// A served publication whose latest collection lists no aggregated SBOM (TPF-257).
const teaNoAggregateLine: ComputedRef<string | null> = computed(() => teaNoAggregateText(teaView.value))
const teaCollections: ComputedRef<any[]> = computed(() => teaCollectionRows(teaView.value?.collections))

function teaPerspectiveNames (): Record<string, string> {
    const names: Record<string, string> = {}
    for (const p of (updatedRelease.value?.componentDetails?.perspectiveDetails || [])) names[p.uuid] = p.name
    return names
}

const teaProfileSourceText: ComputedRef<string> = computed(() => {
    const p = teaView.value?.publication
    if (!p) return ''
    const source = !p.profileSource || p.profileSource === 'DEFAULT'
        ? 'built-in defaults'
        : teaSourceLabel(p.profileSource, p.profileSourceObject, teaPerspectiveNames())
    return source + (p.profileRevision != null ? ', revision ' + p.profileRevision : '')
})

/** The TEA tab shows where the release's effective profile has publishing switched on. */
const teaTabShown: ComputedRef<boolean> = computed(() => teaView.value?.publishing === 'ENABLED' && !isDocumentRound.value)

/** The header badge opens the TEA tab. */
function openTeaTab () {
    if (teaTabShown.value) activeTab.value = 'tea'
}

// A TEA tab that goes away while open (a reload of a release whose publishing is now DISABLED, or
// another release) falls back to Components, as the Support tab does: a value with no pane renders
// a blank tab strip.
watch(teaTabShown, (shown) => {
    if (!shown && activeTab.value === 'tea') activeTab.value = 'components'
})

/**
 * The Regulatory tab: Pro, not a document round, a kind the release offers (switched on for its
 * component, or one it already holds a submission of), and FDA premarket offered (FDAW-164).
 */
const regulatoryTabShown: ComputedRef<boolean> = computed(() => submissionsAvailable(myUser?.installationType)
    && !isDocumentRound.value && regulatoryPackageKinds.value.length > 0 && fdaSwitch.value.offered)

// As the TEA tab: a Regulatory tab that goes away while open falls back to Components.
watch(regulatoryTabShown, (shown) => {
    if (!shown && activeTab.value === 'regulatory') activeTab.value = 'components'
})

// FDAW-24 3.4 (after FDAW-256): the package URL ?tab=regulatory&kind=<kind>&version=<n>. On the routed page only, the
// query opens the Regulatory tab once it shows and again on a same-path query change (a back link from Generated
// artifacts does not remount the view); a tab the user picks writes the query back by replace.
const packageRoute = usePackageRoute({ route, router, uuidprop: props.uuidprop, regulatoryTabShown, activeTab,
    open: () => { handleTabSwitch('regulatory') } })
const packageRouted: ComputedRef<boolean> = computed(() => isRoutedReleaseView(route, props.uuidprop))
const packageSelectedKind: ComputedRef<string | null> = computed(() => packageRouted.value ? selectedKindOf(route) : null)
const packageSelectedVersion: ComputedRef<number | null> = computed(() => packageRouted.value ? selectedVersionOf(route) : null)

/** A tab the user picked: the package query follows it, then the tab's own load. */
async function onTabPicked (tab: string) {
    packageRoute.followTab(tab)
    await handleTabSwitch(tab)
}

// FDAW-24 3.9: which package versions hold which generated artifact, read with the Regulatory tab's kinds (Pro, while
// the tab shows); a failed read leaves the map empty and the table keeps its tag titles.
const packagePartsMap: Ref<Map<string, PackagePartRef[]>> = ref(new Map())
let packagePartsSeq = 0
async function loadPackageParts () {
    const seq = ++packagePartsSeq
    const forRelease = releaseUuid.value
    packagePartsMap.value = new Map()
    if (!regulatoryTabShown.value || !forRelease) return
    try {
        const resp: any = await graphqlClient.query({ query: submissionQueries.ReleasePackagePartsGql,
            variables: { release: forRelease }, fetchPolicy: 'no-cache' })
        if (seq !== packagePartsSeq) return
        packagePartsMap.value = packagePartsByArtifact(resp?.data?.submissionsOfRelease)
    } catch (e) {
        console.warn('Failed to load the package parts of release', e)
    }
}
watch([regulatoryTabShown, releaseUuid], () => { loadPackageParts() })

/**
 * The submission prompt wrote the release's narrative override: refetch, which re-seeds the Support
 * tab's editor from the stored value. A failed refetch leaves the page as it was; the write stands.
 */
async function onSubmissionNarrativeSaved () {
    try {
        await fetchRelease()
    } catch (e) {
        console.warn('Failed to refresh the release after its narrative was saved', e)
    }
}

/**
 * The releases a publish of this release would publish without an SBOM (TPF-257), read on the click
 * and never on page load: the server walks the product's component releases for it. Null when the
 * read failed; the error dialog has then been shown and nothing is to be sent.
 */
async function loadTeaReleasesWithoutSbom (release: string): Promise<TeaReleaseWithoutSbom[] | null> {
    try {
        const resp: any = await graphqlClient.query({
            query: graphqlQueries.ReleaseTeaPublicationNoSbomGql,
            variables: { release },
            fetchPolicy: 'no-cache'
        })
        return resp.data?.releaseTeaPublicationView?.withoutSbom ?? []
    } catch (err: any) {
        await Swal.fire({ titleText: 'Error!', text: teaActErrorText(err), icon: 'error' })
        return null
    }
}

/**
 * Publish, Re-publish and Share with customers (FDAW-39 3.7): the dialogs, the partial-publish list and
 * "Turn on for both" live in runTeaPublishFlow; the act still runs through withTeaProgress.
 * Where teaNoSbomConfirmAvailable holds (TPF-257), a publish or re-publish first reads the releases without
 * an SBOM, the flow's confirmation names them, and the act carries the variables of teaPublishVariables for
 * that list: the no-SBOM policy only when the confirmed dialog named a release. A share (no no-SBOM
 * document) and CE keep the earlier flow.
 */
async function runTeaPublish (mutation: any, noSbomMutation: any, field: string, share: TeaShare | null = null) {
    const view = teaView.value
    if (!view) return
    const askNoSbom = noSbomMutation != null && teaNoSbomConfirmAvailable(myUser?.installationType)
    let withoutSbom: TeaReleaseWithoutSbom[] = []
    if (askNoSbom) {
        const listed = await loadTeaReleasesWithoutSbom(view.release)
        if (listed === null) return
        withoutSbom = listed
    }
    await runTeaPublishFlow({
        client: graphqlClient,
        fire: (...a: any[]) => (Swal.fire as any)(...a),
        progress: (o: any) => { Swal.fire({ ...o, didOpen: () => Swal.showLoading() }) },
        withProgress: async (act: TeaAct, view: any, run: () => Promise<void>) => {
            await withTeaProgress(act, view, async () => {
                await run()
            })
        },
        isOrgAdmin: isOrgAdmin.value,
        org: updatedRelease.value?.org,
        installationType: myUser?.installationType,
        componentOf: (release: string) => updatedRelease.value?.parentReleases?.find((p: any) => p.release === release)?.releaseDetails?.componentDetails?.uuid ?? null,
    }, {
        view,
        names: { component: updatedRelease.value?.componentDetails?.name ?? '', version: updatedRelease.value?.version ?? '', perspectives: teaPerspectiveNames() },
        mutation: askNoSbom ? noSbomMutation : mutation,
        variables: askNoSbom ? teaPublishVariables(view.release, withoutSbom) : { release: view.release },
        withoutSbom,
        field,
        share,
    })
}

/** Share with customers from a package head (FDAW-39 3.8): the TEA publish, or the re-publish of a published release. */
function shareWithCustomers (share: TeaShare) {
    if (teaView.value?.publication) return runTeaPublish(graphqlQueries.RepublishReleaseOnTeaGql, null, 'republishReleaseOnTea', share)
    return runTeaPublish(graphqlQueries.PublishReleaseOnTeaGql, null, 'publishReleaseOnTea', share)
}

/**
 * Runs a TEA act the server completes within the request: one at a time, with the header spinner
 * and a modal that cannot be dismissed until the answer arrives, then the release is refetched.
 * A publish writes to the release (the generated TEA aggregate is bound, the stamped TEI joins its
 * identifiers), so the whole release is reloaded, not only the publication: fetchRelease reloads the
 * generated artifacts and the publication as well. A failed refetch falls back to the publication.
 */
const teaActing: Ref<TeaAct | null> = ref(null)
async function withTeaProgress (act: TeaAct, view: any, run: () => Promise<void>) {
    if (teaActing.value) return
    teaActing.value = act
    Swal.fire({ ...teaActProgress(act, view), didOpen: () => Swal.showLoading() })
    try {
        await run()
    } catch (err: any) {
        await Swal.fire({ titleText: 'Error!', text: teaActErrorText(err), icon: 'error' })
    } finally {
        teaActing.value = null
    }
    await refreshAfterTeaAct()
}

async function refreshAfterTeaAct () {
    try {
        await fetchRelease()
    } catch (e) {
        console.warn('Failed to refresh the release after a TEA act', e)
        await loadTeaPublication()
    }
}

const publishOnTea = () => runTeaPublish(graphqlQueries.PublishReleaseOnTeaGql,
    graphqlQueries.PublishReleaseOnTeaNoSbomGql, 'publishReleaseOnTea')
const republishOnTea = () => runTeaPublish(graphqlQueries.RepublishReleaseOnTeaGql,
    graphqlQueries.RepublishReleaseOnTeaNoSbomGql, 'republishReleaseOnTea')

async function hideOnTea () {
    const view = teaView.value
    if (!view) return
    const answer = await Swal.fire({ ...teaHideConfirm(view) })
    if (!answer.isConfirmed) return
    await withTeaProgress('hide', view, async () => {
        await graphqlClient.mutate({
            mutation: graphqlQueries.HideReleaseOnTeaGql,
            variables: { release: view.release },
            fetchPolicy: 'no-cache'
        })
        await Swal.fire({ title: 'TEA', text: 'Hidden from TEA.', icon: 'success' })
    })
}

const teaRowKey = (row: any) => row.key

const TEA_INFO_ICON_STYLE = 'cursor: pointer; vertical-align: middle; color: #909399;'
const TEA_COPY_ICON_STYLE = 'margin-left: 6px; vertical-align: middle; flex-shrink: 0;'

/** A copy icon for one value; the click copies the full value, never a shortened one. */
function teaCopyIcon (value: string, label: string) {
    return h(NIcon, { class: 'icons clickable', size: 14, style: TEA_COPY_ICON_STYLE, title: 'Copy ' + label,
        'aria-label': 'Copy ' + label, onClick: () => copyToClipboard(value) }, () => h(Copy20Regular))
}

/** An info icon whose hover shows the full value(s); the tooltip stays open while hovered, so its copy icons can be clicked. */
function teaInfoTooltip (testId: string, ariaLabel: string, content: () => any) {
    return h(NTooltip, { trigger: 'hover', placement: 'left', style: 'max-width: 640px;' }, {
        trigger: () => h(NIcon, { size: 18, style: TEA_INFO_ICON_STYLE, 'aria-label': ariaLabel, 'data-testid': testId },
            { default: () => h(Info20Regular) }),
        default: content
    })
}

/**
 * A raw download straight to a file, no dialog: a TEA collection entry at its frozen revision, a
 * generated artifact at its current version. The manual raw download applies the caller's own artifact
 * download permission (for a TEA entry, whatever the publication's TEA visibility).
 */
async function downloadRawArtifactRef (ref: { uuid: string, version: number | null, fileName: string }, mediaType?: string) {
    try {
        const bytes = await downloadArtifactBytes(artifactDownloadUrl(ref.uuid, true, ref.version))
        saveBlob(bytes, ref.fileName, mediaType || undefined)
    } catch (err: any) {
        notify('error', 'Download failed', String(err?.message ?? err))
        console.error(err)
    }
}

const teaEntriesTableFields: DataTableColumns<any> = [
    { key: 'teaUuid', title: 'TEA id' },
    { key: 'revision', title: 'Revision' },
    { key: 'origin', title: 'Origin' },
    { key: 'type', title: 'Type' },
    { key: 'profile', title: 'Profile' },
    { key: 'mediaType', title: 'Media type' },
    {
        key: 'checksum',
        title: 'Checksum',
        render: (row: any) => row.checksums?.length
            ? teaInfoTooltip('tea-entry-checksums', 'Checksums', () => h('div', row.checksums.map((c: any) =>
                h('div', { style: 'display: flex; align-items: center; margin: 2px 0;' }, [
                    h('span', { style: 'word-break: break-all; font-family: monospace;' }, [h('strong', c.alg + ': '), c.value]),
                    teaCopyIcon(c.value, c.alg + ' checksum')
                ]))))
            : h('span', { class: 'text-muted' }, '—')
    },
    {
        key: 'teaUrl',
        title: 'TEA URL',
        render: (row: any) => h('span', { style: 'word-break: break-all;' }, [
            row.teaUrl,
            ...(row.externalUrl ? [h('br'), 'Stored at: ' + row.externalUrl] : []),
            ...(row.withdrawn ? [h('br'), h('strong', { 'data-testid': 'tea-entry-withdrawn' }, row.withdrawn)] : []),
        ])
    },
    {
        key: 'download',
        title: 'Download',
        render: (row: any) => row.download
            ? h(NButton, { size: 'tiny', 'data-testid': 'tea-entry-download', title: 'Download ' + row.download.fileName,
                'aria-label': 'Download ' + row.download.fileName, onClick: () => downloadRawArtifactRef(row.download, row.mediaType) },
            () => 'Download')
            : h('span', { class: 'text-muted', title: row.externalUrl ? 'Stored outside ReARM, at its TEA URL' : 'Not downloadable' },
                row.externalUrl ? 'Stored externally' : '—')
    },
]

const teaCollectionsTableFields: DataTableColumns<any> = [
    {
        type: 'expand',
        renderExpand: (row: any) => h(NDataTable, {
            data: teaMarkWithdrawn(teaEntryRows(row.collection, teaView.value?.apiBase), teaWithdrawn.value.withdrawn),
            columns: teaEntriesTableFields,
            rowKey: teaRowKey,
            size: 'small'
        })
    },
    { key: 'version', title: 'Version' },
    {
        key: 'createdDate',
        title: 'Date',
        render: (row: any) => row.createdDate ? (new Date(row.createdDate)).toLocaleString('en-CA') : ''
    },
    { key: 'reason', title: 'Reason' },
    { key: 'comment', title: 'Comment' },
    {
        key: 'sha256',
        title: 'SHA-256',
        // the sha256 of the collection document as TEA serves it (its strong ETag)
        render: (row: any) => h('span', { style: 'white-space: nowrap;' }, [row.sha256Short,
            h('span', { style: 'margin-left: 5px;' }, [teaInfoTooltip('tea-collection-sha256', 'Full SHA-256', () =>
                h('div', { style: 'display: flex; align-items: center;' }, [
                    h('span', { style: 'word-break: break-all; font-family: monospace;' }, row.sha256),
                    teaCopyIcon(row.sha256, 'SHA-256')
                ]))]),
            teaCopyIcon(row.sha256, 'SHA-256')])
    },
    { key: 'artifactCount', title: 'Artifacts' },
]

function approvalEntryNameById (entryUuid: string): string {
    const ae = approvalEntries.value?.find((e: any) => e.uuid === entryUuid)
    return ae ? ae.approvalName : entryUuid
}

// Omitting approvalEntries asks the backend to target every entry that is
// still actionable; it errors if nothing is pending, which we surface as is.
async function requestApprovals () {
    requestApprovalsPending.value = true
    try {
        await graphqlClient.mutate({
            mutation: graphqlQueries.RequestReleaseApprovalsGqlMutate,
            variables: {
                release: updatedRelease.value.uuid
            }
        })
        await loadApprovalRequests()
        notify('success', 'Requested', 'Approval request sent to eligible approvers.')
    } catch (error: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(error.message), icon: 'error' })
    } finally {
        requestApprovalsPending.value = false
    }
}

const activeApprovalTypes: Ref<any> = ref({})
const newRlzApprovals: Ref<any[]> = ref([])

async function getActiveApprovalTypes() {
    
    let updRlzApprovalsForNew: any[] = []
    let gqlResp = await graphqlClient.query({
        query: gql`
                query activeApprovalTypes {
                    activeApprovalTypes(orgUuid: "${updatedRelease.value.orgDetails.uuid}", appUuid: "${updatedRelease.value.componentDetails.resourceGroup}") {
                        approvalTypes
                    }
                }`
    })
    activeApprovalTypes.value = gqlResp.data.activeApprovalTypes.approvalTypes

    // duplicate approval keys on release to keep track
    let presetApprovalKeys = Object.keys(updatedRelease.value.approvals)
    let updRlzApprovals: any = {}
    Object.keys(activeApprovalTypes.value).forEach(at => {
        updRlzApprovals[at] = updatedRelease.value.approvals[at]
        let approvalObj = {
            type: at,
            modifiable: activeApprovalTypes.value[at]
        }
        updRlzApprovalsForNew.push(approvalObj)
        presetApprovalKeys = presetApprovalKeys.filter(el => { return el !== at })
    })
    // parse remaining approval keys from release
    presetApprovalKeys.forEach(rlzAp => {
        let approvalObj = {
            type: rlzAp,
            modifiable: false
        }
        updRlzApprovalsForNew.push(approvalObj)
        updRlzApprovals[rlzAp] = updatedRelease.value.approvals[rlzAp]
    })
    updatedRelease.value.approvals = updRlzApprovals
    newRlzApprovals.value = updRlzApprovalsForNew
    // axios.get('/api/manual/v1/approvalMatrix/activeApprovalTypes/' + updatedRelease.value.orgDetails.uuid).then(response => {
}

const deployedOnEnvFields: any[] = [
    {
        key: 'env',
        title: 'Environment'
    },
    {
        key: 'approvals',
        title: 'Approvals',
        render(row: any) {
            let el = h('div')
            let els: any[] = []
            row.approvals.forEach((at: any) => {
                let badge = h(NTag, {round: true, size: 'small'}, () => at)
                if(updatedRelease.value.approvals[at] === true){
                    badge = h(NTag, {round: true, size: 'small', type: 'success'}, () => at)
                }else if(updatedRelease.value.approvals[at] === false){
                    badge = h(NTag, {round: true, size: 'small', type: 'error'}, () => at)
                }
                els.push(badge)
            });
            el = h('div', els)
            return el
        }
    },
    {
        key: 'instance',
        title: 'Instance'
    },
    {
        key: 'deployedVersion',
        title: 'Deployed Version'
    },
    {
        key: 'changelog',
        title: 'Changelog',
        render(row: any) {
            let el = h('div','')
            if(row.uuid){
                el = h('div',[
                    h(
                        RouterLink,
                        {
                            to: {
                                name: 'ChangelogView',
                                params: {
                                    release1prop: row.uuid,
                                    release2prop: updatedRelease.value.uuid,
                                    orgprop: updatedRelease.value.orgDetails.uuid,
                                    componenttypeprop: release.value.componentDetails.type,
                                    isrouterlink: 'true'
                                },
                            },
                            target: "_blank"
                        },
                        () => h(renderIcon(GitCompare))
                    ),
                ]) 
            }
            return el
        }
    }
]
const deployedOnEnv: Ref<any[]> = ref([])
const aggregationType: Ref<string> = ref('NONE')


const userPermission: ComputedRef<any> = computed((): any => {
    let userPermission = ''
    if (release.value && release.value.orgDetails) userPermission = commonFunctions.getUserPermission(release.value.orgDetails.uuid, store.getters.myuser).org
    return userPermission
})

const myPerspective: ComputedRef<string> = computed((): string => store.getters.myperspective)

const isWritable : ComputedRef<boolean> = computed((): boolean => componentPageWritable(myUser?.permissions?.permissions, updatedRelease.value?.orgDetails?.uuid, myPerspective.value, updatedRelease.value?.componentDetails?.uuid))

// Organization write (FDAW-14 3.9): the right a bulk support sweep needs. A product-scoped
// writer is isWritable but not this; the controls are rendered disabled with the sentence and
// the server's refusal stays the authority.
const canWriteOrg: ComputedRef<boolean> = computed((): boolean =>
    hasOrgWrite(Object.values(myUser?.permissions?.permissions || {}), release.value?.orgDetails?.uuid))
// FDAW-17 3.10: the Assess findings verb's fact, the server's FINDING_ANALYSIS_WRITE gate (an ADMIN row passes too).
const canWriteFindingAnalysisHere: ComputedRef<boolean> = computed((): boolean =>
    canWriteFindingAnalysis(Object.values(myUser?.permissions?.permissions || {}), release.value?.orgDetails?.uuid))
const ATTEST_ALL_ORG_WRITE_SENTENCE = orgWriteSentence('Attest all shown')
const BULK_ASSESSMENT_ORG_WRITE_SENTENCE = orgWriteSentence('A bulk support assessment')
const BULK_SUPPLIER_ORG_WRITE_SENTENCE = orgWriteSentence('A bulk supplier assignment')

const canUpdateLifecycle: ComputedRef<boolean> = computed((): boolean => {
    const orguuid = updatedRelease.value.orgDetails?.uuid
    if (!orguuid) return false
    const userPermissions: any[] = store.getters.myuser?.permissions?.permissions || []
    if (userPermissions.some((p: any) => p.scope === 'ORGANIZATION' && p.org === orguuid && p.type === 'ADMIN')) return true
    return userPermissions.some((p: any) => p.org === orguuid && (p.type === 'READ_WRITE' || p.type === 'ADMIN') && (p.functions || []).includes('LIFECYCLE_UPDATE'))
})

const isUpdatable: ComputedRef<boolean> = computed(
    (): any => updatedRelease.value.lifecycle === 'DRAFT' )

const isOrgAdmin: ComputedRef<boolean> = computed((): boolean => userPermission.value === 'ADMIN')

const showApprovedEnvOverride: Ref<boolean> = ref(false)
const approvedEnvOverrideValues: Ref<string[]> = ref([])
const approvedEnvOverridePending: Ref<boolean> = ref(false)
const approvedEnvTypes: Ref<string[]> = ref([])

const approvedEnvTypeOptions: ComputedRef<any[]> = computed((): any[] =>
    approvedEnvTypes.value.map((e: string) => ({ label: e, value: e }))
)

async function loadApprovedEnvTypes () {
    if (approvedEnvTypes.value.length > 0) return
    const orgUuid = updatedRelease.value?.orgDetails?.uuid
    if (!orgUuid) return
    const resp = await graphqlClient.query({
        query: graphqlQueries.EnvironmentTypesGql,
        variables: { orgUuid }
    })
    approvedEnvTypes.value = resp.data.environmentTypes || []
}

async function openApprovedEnvOverride () {
    await loadApprovedEnvTypes()
    approvedEnvOverrideValues.value = [...(updatedRelease.value.approvedEnvironments || [])]
    showApprovedEnvOverride.value = true
}

function cancelApprovedEnvOverride () {
    showApprovedEnvOverride.value = false
    approvedEnvOverrideValues.value = []
}

async function saveApprovedEnvOverride () {
    approvedEnvOverridePending.value = true
    try {
        const resp = await graphqlClient.mutate({
            mutation: gql`
                mutation overrideApprovedEnvironments($releaseUuid: ID!, $approvedEnvironments: [String!]!) {
                    overrideApprovedEnvironments(releaseUuid: $releaseUuid, approvedEnvironments: $approvedEnvironments) {
                        uuid
                        approvedEnvironments
                    }
                }`,
            variables: {
                releaseUuid: updatedRelease.value.uuid,
                approvedEnvironments: approvedEnvOverrideValues.value
            }
        })
        if (resp.data && resp.data.overrideApprovedEnvironments) {
            updatedRelease.value.approvedEnvironments = resp.data.overrideApprovedEnvironments.approvedEnvironments || []
        }
        notify('success', 'Saved', 'Approved environments overridden.')
        showApprovedEnvOverride.value = false
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    } finally {
        approvedEnvOverridePending.value = false
    }
}

// Findings recompute: refreshes this release's metrics from CURRENT scan +
// KEV state (no Dependency-Track re-scan) -- the per-release remedy for
// stored metrics gone stale, e.g. KEV membership that arrived after the
// release was last scanned.
const recomputeFindingsPending: Ref<boolean> = ref(false)
async function recomputeFindings () {
    if (recomputeFindingsPending.value) return
    recomputeFindingsPending.value = true
    try {
        await graphqlClient.mutate({
            mutation: gql`
                mutation recomputeReleaseFindings($releaseUuid: ID!) {
                    recomputeReleaseFindings(releaseUuid: $releaseUuid)
                }`,
            variables: { releaseUuid: updatedRelease.value.uuid }
        })
        notify('success', 'Recomputed', 'Findings recomputed from current scan and KEV state.')
        await fetchRelease()
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    } finally {
        recomputeFindingsPending.value = false
    }
}

const reconcileSbomPending: Ref<boolean> = ref(false)
async function reconcileReleaseSbom () {
    if (reconcileSbomPending.value) return
    reconcileSbomPending.value = true
    try {
        await graphqlClient.mutate({
            mutation: gql`
                mutation reconcileReleaseSbomComponents($releaseUuid: ID!) {
                    reconcileReleaseSbomComponents(releaseUuid: $releaseUuid)
                }`,
            variables: { releaseUuid: updatedRelease.value.uuid }
        })
        notify('success', 'Reconciled', 'SBOM components reconciled for this release.')
        await fetchRelease()
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    } finally {
        reconcileSbomPending.value = false
    }
}

// SBOM Components tab Reconcile button — schedules the reconcile and busts the
// local list/graph caches so the next render picks up the rebuilt inventory
// once the every-minute scheduler completes (visible via the "reconcile pending"
// tag in the meantime).
async function reconcileSbomFromTab () {
    await reconcileReleaseSbom()
    sbomComponentsLoaded.value = false
    sbomGraphLoaded.value = false
    sbomGraphByUuid.value = {}
    sbomGraphDirty.value = true
    if (sbomViewMode.value === 'list') {
        await loadSbomComponents(true)
    } else if (sbomViewMode.value === 'tree') {
        await ensureSbomGraphLoaded(true)
    }
}

// Release SBOM Components tab — list view query (cheap: no dependencies/dependedOnBy).
// The detail modal (ReleaseSbomComponentGraph) loads the deeper graph on demand;
// both queries hit Apollo cache-first so the tree view and the modal share results.
// sbomComponents / loading / loaded now come from useSbomComponentsPaging below.
const sbomGraphLoading: Ref<boolean> = ref(false)
const sbomGraphLoaded: Ref<boolean> = ref(false)
const sbomGraphByUuid: Ref<Record<string, any>> = ref({})
// When true, the next ensureSbomGraphLoaded() will hit the network instead of
// using Apollo's cache. Set by the Refresh button so the tree view re-pulls
// after reconcile changes.
const sbomGraphDirty: Ref<boolean> = ref(false)

// Server-side filter and paging for the list view.
//
// The search used to be a client-side computed over the whole loaded release, and the
// support filter did not exist here at all. Both moved to the server, and the search move
// is a consequence of the filter move rather than an optimisation: ATTESTED/UNATTESTED are
// evaluated with the SAME predicate the release-scoped coverage gauge counts with, so a
// client-side filter over a partially-loaded release could disagree with that number. One
// filter, evaluated once, server-side. (The gauge itself lands in the next step of this
// series; the constraint is on the filter regardless of what is rendered beside it today.)
//
// Note the search semantics changed with the move: the server matches the CANONICAL PURL
// only, where the old client filter also matched name/version/group/type. The purl contains
// group, name and version for every ecosystem we ingest, so this is narrower in form rather
// than in practice; the placeholder says so.
//
// The state and the loaders live in useSbomComponentsPaging, not here. Review found three
// ordering bugs in the inline version -- a load-more landing after a filter change, two
// searches resolving out of order, and a trailing debounce firing after navigation, which
// left release B showing release A's components permanently. All three need a request fence,
// and a fence is only trustworthy if every assignment goes through it, which is not
// reviewable spread through a 6,000-line component. See useSbomComponentsPaging.spec.ts.
const sbomPaging = useSbomComponentsPaging({
    client: graphqlClient as any,
    releaseUuid: () => updatedRelease.value?.uuid,
    onError: (msg: string) => notify('error', 'Error', commonFunctions.parseGraphQLError(msg)),
    // Only a genuine data reload should invalidate the dependency-graph cache. A filter or
    // search change alters the QUERY, not the rows, and forcing a full graph re-fetch on
    // every settled keystroke was the previous behaviour.
    onDataReplaced: () => { if (sbomForceRefreshPending) { invalidateSbomGraph(); sbomForceRefreshPending = false } }
})
const sbomComponents = sbomPaging.items
const sbomComponentsLoading = sbomPaging.loading
const sbomComponentsLoaded = sbomPaging.loaded
const sbomFilteredTotal = sbomPaging.totalCount
const sbomHasMore = sbomPaging.hasMore
const sbomPageLoading = sbomPaging.loadingMore
const sbomSearchQueryInput = sbomPaging.searchInput
const sbomAttestationFilter = sbomPaging.filter
const sbomAppliedFilter = sbomPaging.appliedFilter
const sbomAppliedSearch = sbomPaging.appliedSearch
// FDAW-22 3.6 item 3a: the gap group the rows on screen were fetched under, and its label
const sbomAppliedGap = sbomPaging.appliedGap
const sbomAppliedGapLabel = sbomPaging.appliedGapLabel

// Labels key off the APPLIED filter, never the control: during the debounce and any
// in-flight request they differ, and "3 matching" over unfiltered rows is a claim about the
// data that is not true yet.
const sbomFilterIsActive: ComputedRef<boolean> = computed(
    (): boolean => sbomAppliedFilter.value !== 'ALL' || !!sbomAppliedSearch.value || sbomAppliedGap.value !== null || sbomPaging.viewFiltersApplied.value)

// Labels say what the filter MEANS for disclosure, not just the enum name: "Not disclosed"
// is the operator's word for UNATTESTED, and it is the same population the coverage gauge
// counts as missing. Typed against the union so a typo cannot ship an option the server
// rejects -- the adjacent SUPPORT_TAG map learned that lesson already.
const sbomAttestationFilterOptions: Array<{ label: string, value: SupportAttestationFilter }> = [
    { label: 'All components', value: 'ALL' },
    { label: 'Support disclosed', value: 'ATTESTED' },
    { label: 'Not disclosed', value: 'UNATTESTED' }
]

let sbomForceRefreshPending = false

function invalidateSbomGraph () {
    sbomGraphLoaded.value = false
    sbomGraphByUuid.value = {}
    sbomGraphDirty.value = true
}

function onSbomFilterChange () { sbomPaging.onFilterChange() }
function onSbomSearchInput () { sbomPaging.onSearchInput() }
function loadMoreSbomComponents () { sbomPaging.loadMore() }

async function loadSbomComponents (forceRefresh: boolean = false) {
    if (forceRefresh) sbomForceRefreshPending = true
    await sbomPaging.load(forceRefresh)
    // The gauge loads with the list, and ONLY with the list. Not from loadMore, and not from
    // a filter or search change: coverage is release-scoped, so paging and filtering move
    // the rows on screen without moving the number above them. Wiring it to those would make
    // the gauge flicker on every keystroke while reporting the same value.
    await loadSbomCoverage()
}

// Bulk attestation over the current filter (FDA-Readiness-1 PR5.4).
//
// The walk and the writes live in useBulkAttest; this is selection, confirmation and
// reporting. The confirmation is the load-bearing part: a sweep writes a regulatory claim
// across up to five thousand components on one click, and there is no bulk undo.
const bulk = useBulkAttest()
const bulkModalOpen: Ref<boolean> = ref(false)
const bulkStage: Ref<'compose' | 'confirm' | 'done'> = ref('compose')
const bulkForm: BulkAttestInput = reactive(emptyBulkForm())
/**
 * A collected selection carries the filter and search it was walked under. Kept WITH the
 * ids rather than read live at confirm and submit time: the search debounce can reassign
 * the applied filter behind the open modal. Reading
 * it live would let the confirmation describe one set while writing another, and would
 * evaluate the concurrent-write check against a filter the walk never used.
 */
interface BulkSelection extends Omit<BulkCollectResult, 'refused'> {
    filter: SupportAttestationFilter
    search: string
    // FDAW-22: the gap group the walk ran under, and its label for the confirmation
    gap: SupportGapFilterInput | null
    gapLabel: string | null
}

const emptyBulkSelection = (): BulkSelection =>
    ({ ids: [], backlogTotal: 0, sample: [], labels: {}, walked: {}, filter: 'UNATTESTED', search: '', gap: null, gapLabel: null })

const bulkCollected: Ref<BulkSelection> = ref(emptyBulkSelection())
const bulkResult: Ref<BulkOutcome | null> = ref(null)
const bulkAppliedLabel: ComputedRef<string> = computed(
    (): string => filterLabel(bulkCollected.value.filter))
const bulkAssessedAt: Ref<string> = ref('')
/** Shown components (the walk), By ecosystem or By namespace, and the release scope (FDAW-14 3.9). */
const bulkSelector: BulkSelectorChoice = reactive(emptySelectorChoice())
const bulkSelectorCount: Ref<SelectorCount | null> = ref(null)
const bulkTab: Ref<'support' | 'hashes' | 'supplier'> = ref('support')
const bulkHashesHead: Ref<string | null> = ref(null)
/** The dialog's title follows its half (FDAW-396 walk item 10). */
const bulkModalTitle = computed(() => bulkDialogTitle(bulkTab.value))
/** The Missing hashes half shows its result screen: the footer reads Close (FDAW-396 walk item 11). */
const bulkHashesDone = ref(false)
function onHashesDone (finished: boolean) { bulkHashesDone.value = finished }
/** The Supplier half (FDAW-15 3.6): the two selector forms only, a supplier and a reason. */
const bulkSupplierSelector: BulkSelectorChoice = reactive(emptySupplierSelectorChoice())
const bulkSupplierForm: BulkSupplierInput = reactive(emptySupplierForm())
const bulkSupplierErrors: ComputedRef<string[]> = computed(
    (): string[] => validateSupplierSweep(bulkSupplierSelector, bulkSupplierForm))
/** True while the confirm stage's count is in flight: the form is frozen so the count matches what is sent. */
const bulkSupplierCounting: Ref<boolean> = ref(false)
/** The half the shown result was composed on, so the counts line says what was written. */
const bulkResultHalf: Ref<'support' | 'supplier'> = ref('support')
const bulkSupplierCountLine: ComputedRef<string> = computed((): string => bulkSelectorCount.value
    ? (bulkSelectorCount.value.overCap ? SUPPLIER_SELECTOR_OVER_CAP_TEXT
        : bulkSelectorCount.value.matched === 0
            ? selectorNoMatchText(bulkSupplierSelector, bulkSupplierSelector.scope)
            : selectorCountText(bulkSelectorCount.value.matched, bulkSupplierSelector.scope))
    : '')
const bulkSelectorCountLine: ComputedRef<string> = computed((): string => bulkSelectorCount.value
    ? (bulkSelectorCount.value.overCap ? SELECTOR_OVER_CAP_TEXT
        : bulkSelectorCount.value.matched === 0
            ? selectorNoMatchText(bulkSelector, bulkSelector.scope)
            : selectorCountText(bulkSelectorCount.value.matched, bulkSelector.scope))
    : '')

// What still needs each fact in this release (FDAW-171 3.4). The rules are in bulkNeeds.ts; this loads and shows.
const bulkNeeds: Ref<ReleaseNeeds | null> = ref(null)
const bulkNeedsLoading: Ref<boolean> = ref(false)
const bulkNeedsError: Ref<string | null> = ref(null)
/** Errors render only once Review was clicked (item 12); reset at open and on a change of half. */
const bulkAttempted: Ref<boolean> = ref(false)
const bulkSupplierAttempted: Ref<boolean> = ref(false)
/** The rows the ecosystem fields offer from; null while loading, on error or above the cap. */
const bulkNeedsRows: ComputedRef<ReleaseNeedsRow[] | null> = computed(() =>
    (bulkNeeds.value && !bulkNeeds.value.tooMany ? bulkNeeds.value.rows : null))
/** The kind the server will give the support sweep, over the variables the write sends (F-1). */
const bulkSupportKind: ComputedRef<SupportSweepKind> = computed(() => supportSweepKind(bulkSupportVariables(bulkForm)))
// FDAW-377: what the explicit sweep will do to each walked row (3.4)
const bulkForecast: ComputedRef<SweepForecast> = computed(() => forecastSweep(bulkSupportKind.value, bulkForm,
    bulkCollected.value.ids, bulkCollected.value.walked))
const bulkEosCountLine = computed(() => eosSweepCountLine(bulkForecast.value, bulkCollected.value.backlogTotal))
const bulkConfirmSkips = computed(() => bulkConfirmSkipLine(bulkSupportKind.value, bulkForecast.value))
const bulkConfirmWithdrawn = computed(() => bulkConfirmWithdrawnLine(bulkSupportKind.value, bulkForm, bulkForecast.value))
const bulkResultWithdrawn = computed(() => (bulkResult.value && bulkResultHalf.value === 'support'
    ? bulkResultWithdrawnLine(bulkResult.value.results, bulkCollected.value.walked) : null))
const bulkLevelNeedRows: ComputedRef<ReleaseNeedsRow[]> = computed(() => (bulkNeedsRows.value && bulkNeeds.value
    ? levelNeedRows(bulkNeedsRows.value, bulkNeeds.value.unattested) : []))
const bulkEosNeedRows: ComputedRef<ReleaseNeedsRow[]> = computed(() =>
    (bulkNeedsRows.value ? endOfSupportNeedRows(bulkNeedsRows.value) : []))
const bulkSupportNeeds = computed(() => {
    if (!bulkNeedsRows.value) return null
    const eos = bulkSupportKind.value === 'END_OF_SUPPORT'
    const all = eos ? bulkEosNeedRows.value : bulkLevelNeedRows.value
    return needsSummary(all, matchingRows(all, bulkSelector), eos ? 'endOfSupport' : 'support', bulkSelector)
})
const bulkSupportOtherLine: ComputedRef<string | null> = computed(() => (bulkNeedsRows.value
    ? otherSupportNeedLine(bulkSupportKind.value, bulkLevelNeedRows.value.length, bulkEosNeedRows.value.length)
    : null))
const bulkSupportNeedsNote: ComputedRef<string | null> = computed(() => {
    if (!isSelectorForm(bulkSelector)) return needsShownNote(filterLabel(sbomAppliedFilter.value), sbomAppliedGapLabel.value)
    return bulkSelector.scope === 'ORGANIZATION' ? NEEDS_ORG_SCOPE_NOTE : null
})
const bulkSupplierNeeds = computed(() => {
    if (!bulkNeedsRows.value) return null
    const all = supplierNeedRows(bulkNeedsRows.value)
    return needsSummary(all, matchingRows(all, bulkSupplierSelector), 'supplier', bulkSupplierSelector)
})
const bulkSupplierNeedsNote: ComputedRef<string> = computed(() => NEEDS_SUPPLIER_NOTE)

/**
 * Loads the needs lists. Its own generation counter (F-3): collectBulkTargets and collectSupplierCount bump
 * bulkGen on every Review, so sharing it would drop a load a Review overtakes. Only a newer refreshBulkNeeds
 * supersedes a load, and that one owns bulkNeedsLoading from then on.
 */
let bulkNeedsGen = 0
async function refreshBulkNeeds () {
    const gen = ++bulkNeedsGen
    bulkNeedsLoading.value = true
    bulkNeedsError.value = null
    try {
        const needs = await loadReleaseNeeds(graphqlClient as any, updatedRelease.value.uuid)
        if (gen === bulkNeedsGen) bulkNeeds.value = needs
    } catch (err: any) {
        if (gen === bulkNeedsGen) {
            bulkNeeds.value = null
            bulkNeedsError.value = commonFunctions.parseGraphQLError(err?.message || String(err))
        }
    } finally {
        if (gen === bulkNeedsGen) bulkNeedsLoading.value = false
    }
}

// A change of half starts its errors hidden again (item 12).
watch(bulkTab, () => {
    bulkAttempted.value = false
    bulkSupplierAttempted.value = false
    // switching half remounts the Missing hashes panel on its form (FDAW-396)
    bulkHashesDone.value = false
})
const END_OF_SUPPORT_UNKNOWN_OPTIONS = justifiedUnknownOptions(END_OF_SUPPORT_CODES)

/** Failures grouped by message: 800 identical validation errors are one line, not 800. */
const bulkFailureGroups: ComputedRef<Record<string, number>> = computed(() => {
    const out: Record<string, number> = {}
    for (const r of bulkResult.value?.results ?? []) {
        if (r.outcome !== 'FAILED') continue
        const key = r.message || 'no reason given'
        out[key] = (out[key] ?? 0) + 1
    }
    return out
})

/** Every entry not written, grouped by reason; the rules are in groupNotWritten. */
const bulkNotWritten: ComputedRef<NotWrittenGroup[]> = computed(() => bulkResult.value
    ? groupNotWritten(bulkCollected.value.ids, bulkResult.value, bulkCollected.value.labels)
    : [])

const bulkPercent: ComputedRef<number> = computed((): number =>
    Math.round(100 * bulk.progress.value / Math.max(bulkCollected.value.ids.length, 1)))

/** The operator's word for a filter value, never the raw wire enum. */
function filterLabel (value: string): string {
    return sbomAttestationFilterOptions.find(o => o.value === value)?.label ?? value
}

/** Same for the party, which the confirmation must show: it is exported on the BOM. */
function partyLabel (value: SupportParty | null): string {
    if (!value) return 'not stated'
    return PARTY_OPTIONS.find(o => o.value === value)?.label ?? value
}

const bulkErrors: ComputedRef<string[]> = computed(
    (): string[] => [...validateSelector(bulkSelector), ...validateBulkInput(bulkForm)])

function bulkBackToCompose () { bulkStage.value = 'compose' }

/** The bulk dialog, on the half a caller names (FDAW-16 3.8: a readiness verb opens it on its own half). */
function openBulkAttest (half: 'support' | 'hashes' | 'supplier' = 'support', preferredHead: string | null = null) {
    // Invalidates any walk still running from a previous open.
    bulkGen += 1
    // A refusal from the previous open ("7412 components, more than the 5000 a browser
    // sweep will attempt") lives on the composable, not here, and is cleared only inside
    // collect/submit -- so without this the operator narrows their filter and is met by a
    // fresh empty form still carrying the old refusal.
    bulk.error.value = null
    // "Stop after this batch" tells the operator re-running is safe and completes the
    // remainder, but the only way back in is through here. Wiping the form would make them
    // retype level, party, justification, date and reason from memory, so the second half
    // of one sweep could carry a different justification than the first. Keep it after a
    // deliberate stop; clear it otherwise.
    const resuming = bulkResult.value?.stoppedEarly === true
    bulkStage.value = 'compose'
    bulkResult.value = null
    bulkCollected.value = emptyBulkSelection()
    if (!resuming) Object.assign(bulkForm, emptyBulkForm())
    if (!resuming) Object.assign(bulkSelector, emptySelectorChoice())
    Object.assign(bulkSupplierSelector, emptySupplierSelectorChoice())
    Object.assign(bulkSupplierForm, emptySupplierForm())
    bulkSupplierCounting.value = false
    bulkSelectorCount.value = null
    bulkTab.value = half
    bulkHashesDone.value = false
    bulkHashesHead.value = preferredHead
    bulkAttempted.value = false
    bulkSupplierAttempted.value = false
    bulkGapsFact.value = null
    bulkModalOpen.value = true
    if (updatedRelease.value?.uuid) refreshBulkNeeds()
}

/**
 * A readiness row's verb from the draft card on the Regulatory tab (FDAW-16 3.8). Each opens the place that
 * fixes it; the write is that place's own, under its own right. The cover summary is the panel's prompt.
 */
async function onReadinessFix (verb: string, keys: string[] = [], truncated = false, rule = '', releaseSbom: string | null = null) {
    if (verb === 'ADD_SUPPLIERS') openBulkAttest('supplier')
    // FDAW-536 (reverses FDAW-22 3.6 item 3b): every support row opens the dialog on its Support half; the level and
    // end-of-support rows remember their Gaps tab for the dialog's per-component link
    else if (verb === 'ASSESS_SUPPORT') {
        const landing = supportFixLanding(rule)
        openBulkAttest('support')
        bulkGapsFact.value = landing === 'DIALOG' ? null : landing
    }
    else if (verb === 'JUSTIFY_HASHES') openBulkAttest('hashes', releaseSbom)
    else if (verb === 'DESCRIBE_VENDORED') {
        vendoredExpanded.value = ['unidentified']
        await goToSbomComponents()
    }
    // FDAW-17 3.3: the findings of the release, the suppressed ones shown, KEV-only off; FDAW-169 3.5: only the
    // findings the row names (its item keys)
    else if (verb === 'ASSESS_FINDINGS' && updatedRelease.value?.uuid) {
        await viewDetailedVulnerabilitiesForRelease(updatedRelease.value.uuid, '', '', { kevOnly: false, showSuppressed: true,
            findingKeys: keys, findingKeysTruncated: truncated })
    }
    // FDAW-165 3.9: the organization-wide assessments of this release, each confirmable for it
    else if (verb === 'CONFIRM_ORG_ASSESSMENTS' && updatedRelease.value?.uuid) {
        showConfirmOrgAssessments.value = true
    }
    // FDAW-173 3.4: the Open links of rows whose source has no verb of its own
    else if (verb === 'SOURCE_SBOM_COMPONENTS') await goToSbomComponents()
    else if (verb === 'SOURCE_DEVICE_DATES' || verb === 'SOURCE_PACKAGE_SETTINGS') {
        const org = updatedRelease.value?.org || updatedRelease.value?.orgDetails?.uuid
        const component = updatedRelease.value?.componentDetails?.uuid
        if (org && component) {
            router.push(componentSettingsRoute(org, component, updatedRelease.value?.componentDetails?.type,
                verb === 'SOURCE_DEVICE_DATES' ? 'device' : 'regulatory'))
        }
    }
}

/** FDAW-165 3.9: the dialog for row 19, and the panel's draft read again after a confirmation (it now says rebuild). */
const showConfirmOrgAssessments = ref(false)
const submissionsPanel = ref<any>(null)
async function onOrgAssessmentsConfirmed () {
    await submissionsPanel.value?.read?.()
}

/**
 * Walk the CURRENTLY APPLIED filter and collect ids. Writes nothing.
 *
 * Uses the applied filter and search, never the live inputs: during the search debounce
 * those differ, and sweeping what the box says rather than what the list shows is exactly
 * how an operator attests the wrong set.
 */
let bulkGen = 0

async function collectBulkTargets () {
    if (!updatedRelease.value?.uuid) return
    // Review is enabled on an invalid form so the errors can show (FDAW-171 D-6): show them and stop.
    bulkAttempted.value = true
    if (bulkErrors.value.length) return
    // Generation guard, same as attestGen below and for the same reason -- which I had
    // already fixed once in this file and did not carry across. The walk is awaited and the
    // modal stays closable while it runs, so closing and reopening lets a late collect land
    // on the reopened form: it jumps to confirm holding the PREVIOUS search's ids while the
    // screen renders the CURRENT filter beside them. A confirmation describing a different
    // set than it will write is the one failure this stage exists to prevent.
    const gen = ++bulkGen
    // The selector forms do not walk: the confirm stage shows the server's count for the same
    // selector and scope the write will send, and over the cap the confirm is disabled.
    if (isSelectorForm(bulkSelector)) {
        bulk.error.value = null
        bulkSelectorCount.value = null
        try {
            const count = await fetchSelectorCount(graphqlClient as any, updatedRelease.value.orgDetails.uuid,
                bulkSelector, updatedRelease.value.uuid)
            if (gen !== bulkGen) return
            bulkSelectorCount.value = count
            bulkCollected.value = emptyBulkSelection()
            bulkStage.value = 'confirm'
        } catch (err: any) {
            if (gen === bulkGen) bulk.error.value = commonFunctions.parseGraphQLError(err?.message || String(err))
        }
        return
    }
    const res = await bulk.collect(graphqlClient as any, updatedRelease.value.uuid,
        sbomAppliedFilter.value, sbomAppliedSearch.value, sbomAppliedGap.value)
    if (gen !== bulkGen) return
    if (res.refused) return
    // Pinned alongside the ids: the confirmation must describe -- and the write must use --
    // the filter the walk actually ran under, not whatever the list is showing by the time
    // the operator reads it.
    bulkCollected.value = {
        ids: res.ids, backlogTotal: res.backlogTotal, sample: res.sample, labels: res.labels, walked: res.walked,
        filter: sbomAppliedFilter.value, search: sbomAppliedSearch.value,
        gap: sbomAppliedGap.value, gapLabel: sbomAppliedGapLabel.value
    }
    bulkStage.value = 'confirm'
}

async function runBulkAttest () {
    bulkResultHalf.value = 'support'
    // Re-checked at the moment of the write, not only at the moment of the click that led
    // here. The compose stage stays mounted through the walk, so the values validated
    // before "Review selection" are not necessarily the values about to be sent -- and
    // reason is a UI-only requirement the server will not enforce for us.
    if (bulkErrors.value.length) { bulkStage.value = 'compose'; return }
    // One instant for the whole sweep, captured HERE -- at the moment the operator confirms,
    // not per write. The sweep is one act of assessment.
    bulkAssessedAt.value = new Date().toISOString().replace(/\.\d{3}Z$/, 'Z')
    // The same assessedAt with every form, the selector forms included (r3, F-7).
    if (isSelectorForm(bulkSelector)) {
        if (bulkSelectorCount.value?.overCap || bulk.submitting.value) return
        // The composable's flag, so the modal locks and a second click cannot send a second sweep.
        bulk.submitting.value = true
        try {
            bulkResult.value = await submitBySelector(graphqlClient as any, updatedRelease.value.orgDetails.uuid,
                bulkSelector, updatedRelease.value.uuid, { ...bulkForm, assessedAt: bulkAssessedAt.value })
        } finally {
            bulk.submitting.value = false
        }
    } else {
        bulkResult.value = await bulk.submit(graphqlClient as any, bulkCollected.value.ids,
            { ...bulkForm, assessedAt: bulkAssessedAt.value }, bulkCollected.value.filter)
    }
    bulkStage.value = 'done'
    refreshBulkNeeds()
    // The gauge and the list both moved. Reported separately from the write, same as the
    // per-component path below: a stale list after 800 successful attestations is not a
    // failed sweep, and a bare red "Error" over "800 attested." leaves the operator unable
    // to tell which half went wrong.
    try {
        await loadSbomComponents(true)
    } catch (err: any) {
        notify('warning', 'Attested, but the list did not refresh',
            'The attestations were written. The list and coverage above may be stale until'
            + ' you reload: ' + commonFunctions.parseGraphQLError(err.message))
    }
}

/**
 * The Supplier half's confirm stage: the server's count for the same selector and scope the
 * sweep will send (supportBulkSelectorCount, the support half's query and gate). No walk.
 */
async function collectSupplierCount () {
    bulkSupplierAttempted.value = true
    if (!updatedRelease.value?.uuid || bulkSupplierErrors.value.length || !canWriteOrg.value) return
    const gen = ++bulkGen
    bulk.error.value = null
    bulkSelectorCount.value = null
    bulkSupplierCounting.value = true
    try {
        const count = await fetchSelectorCount(graphqlClient as any, updatedRelease.value.orgDetails.uuid,
            bulkSupplierSelector, updatedRelease.value.uuid)
        if (gen !== bulkGen) return
        bulkSelectorCount.value = count
        bulkCollected.value = emptyBulkSelection()
        bulkStage.value = 'confirm'
    } catch (err: any) {
        if (gen === bulkGen) bulk.error.value = commonFunctions.parseGraphQLError(err?.message || String(err))
    } finally {
        if (gen === bulkGen) bulkSupplierCounting.value = false
    }
}

/** One bulkSetSbomComponentSupplierBySelector: one call, no walk, no batching. */
async function runBulkSupplier () {
    if (bulkSupplierErrors.value.length) { bulkStage.value = 'compose'; return }
    if (!canWriteOrg.value || bulkSelectorCount.value?.overCap || bulk.submitting.value) return
    bulk.submitting.value = true
    try {
        bulkResult.value = await submitSupplierBySelector(graphqlClient as any, updatedRelease.value.orgDetails.uuid,
            bulkSupplierSelector, updatedRelease.value.uuid, { ...bulkSupplierForm })
        bulkResultHalf.value = 'supplier'
    } finally {
        bulk.submitting.value = false
    }
    bulkStage.value = 'done'
    refreshBulkNeeds()
}

// Per-component attestation form (FDA-Readiness-1 PR5.3).
//
// The rules about when a save is allowed live in useAttestationForm, outside this file, so
// they can be tested; what follows is opening, saving and refreshing.
const attestForm = useAttestationForm()
const attestModalOpen: Ref<boolean> = ref(false)
const attestRow: Ref<any> = ref(null)
/** What the open form writes to: a component row, or a described vendored node (FDAW-15 3.6). */
const attestTarget: Ref<AttestTarget | null> = ref(null)
const attestLoading: Ref<boolean> = ref(false)
const attestSaving: Ref<boolean> = ref(false)
const attestNothingPublishedText: Ref<string> = ref('')

// The party is an attribute OF the attestation -- who the claim is about, first party or
// third -- so it belongs inside the form rather than beside it as its own control.
// Typed against the union so a value the backend does not declare is a COMPILE error. The
// first version of this array invented two, and they failed only at request time -- wearing
// the costume of an out-of-date server.
const PARTY_OPTIONS: Array<{ label: string, value: SupportParty }> = [
    { label: 'First party (our own component)', value: 'FIRST_PARTY' },
    { label: 'Third party (someone else\'s project)', value: 'THIRD_PARTY' }
]
// One row per milestone: its date and the notes that justify it.
const MILESTONE_FIELDS: Array<{ type: SupportMilestoneType, field: string, label: string }> = [
    { type: 'END_OF_GUARANTEED_SUPPORT', field: 'endOfGuaranteedSupportDate',
        label: 'End of guaranteed support' },
    { type: 'END_OF_SUPPORT', field: 'endOfSupportDate', label: 'End of support' },
    { type: 'END_OF_LIFE', field: 'endOfLifeDate', label: 'End of life (end of sale)' }
]

const MILESTONE_CLEAR_OPTIONS: Array<{ label: string, value: SupportMilestoneType }> = [
    { label: 'End of guaranteed support', value: 'END_OF_GUARANTEED_SUPPORT' },
    { label: 'End of support', value: 'END_OF_SUPPORT' },
    { label: 'End of life', value: 'END_OF_LIFE' }
]

let attestGen = 0

async function openAttestForm (row: any) {
    // Generation guard. attestRow is set synchronously but the seed load is awaited, so
    // cancelling and opening a different component can land A's attestation in a form whose
    // row is B -- and the save then diffs A's baseline and writes the result to B's uuid.
    // An attestation recorded against the wrong component is silent and near-undetectable.
    const gen = ++attestGen
    attestRow.value = row
    attestTarget.value = { kind: 'component', uuid: row.component?.uuid || row.sbomComponentUuid }
    attestNothingPublishedText.value = ''
    attestModalOpen.value = true
    attestLoading.value = true
    try {
        const res = await loadSbomComponentSupportDetail(
            graphqlClient as any, updatedRelease.value.uuid,
            row.component?.uuid || row.sbomComponentUuid)
        if (gen !== attestGen) return
        attestForm.open(res.attestation)
    } catch (err: any) {
        if (gen !== attestGen) return
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
        attestModalOpen.value = false
    } finally {
        if (gen === attestGen) attestLoading.value = false
    }
}

/**
 * The vendored target (FDAW-51 3.3.1): the same modal, seeded from the node's component as
 * releaseUnidentifiedComponents serves it, never from getReleaseSbomComponentGraph, which
 * answers null for a row with no artifact mapping. The same attestGen counter as
 * openAttestForm, so a late seed of one target cannot land in a form opened for the other.
 */
async function openVendoredAttestForm (vrow: VendoredRow) {
    const gen = ++attestGen
    attestRow.value = null
    attestTarget.value = { kind: 'vendored', releaseUuid: updatedRelease.value.uuid, name: vrow.name,
        version: vrow.version }
    attestNothingPublishedText.value = ''
    attestModalOpen.value = true
    attestLoading.value = true
    try {
        const res = await loadVendoredSupportDetail(
            graphqlClient as any, updatedRelease.value.uuid, vrow.name, vrow.version)
        if (gen !== attestGen) return
        attestForm.open(res.attestation)
    } catch (err: any) {
        if (gen !== attestGen) return
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
        attestModalOpen.value = false
    } finally {
        if (gen === attestGen) attestLoading.value = false
    }
}

/** Closing invalidates any in-flight seed of either target, so a late response cannot reopen or reseed. */
function cancelAttest () {
    attestGen += 1
    attestLoading.value = false
    attestModalOpen.value = false
}

function applyNothingPublished () {
    attestForm.assessedNothingPublished(attestNothingPublishedText.value)
    attestNothingPublishedText.value = ''
}

async function saveAttestation () {
    // Guarded here as well as by the disabled button: a double-click on OK is the classic
    // way a modal fires twice, and the second write would bump the audit revision again.
    if (attestSaving.value || !attestForm.canSubmit()) return
    attestSaving.value = true
    let saved = false
    const done: Array<Record<string, unknown>> = []
    let attestFailedTotal = 0
    try {
        // SERIALISED: the mutation takes one supportNotes argument, so notes for two
        // milestones in one call would land on both. One call per edited milestone, each
        // its own audit revision -- honest rather than clever. Sequential, not parallel:
        // they touch the same optimistic-locked row.
        const target: AttestTarget = attestTarget.value ?? { kind: 'component',
            uuid: attestRow.value.component?.uuid || attestRow.value.sbomComponentUuid }
        const sets = attestForm.variableSets(target)
        attestFailedTotal = sets.length
        try {
            for (const vars of sets) {
                if (target.kind === 'vendored') await setVendoredComponentSupportVars(graphqlClient as any, vars)
                else await setSbomComponentSupportVars(graphqlClient as any, vars)
                done.push(vars)
            }
            attestModalOpen.value = false
        } finally {
            // PARTIAL SUCCESS IS REAL on a serialised save, and reporting it as a plain
            // failure is worse than useless: the operator resubmits, and the milestone that
            // already landed is written a second time -- re-stamping its lastAssessed for an
            // assessment that happened once. Fold what landed into the baseline so a retry
            // sends only the remainder.
            if (done.length) attestForm.markSaved(done)
        }
        saved = true
    } catch (err: any) {
        if (done.length) {
            notify('warning', `Saved ${done.length} of ${attestFailedTotal} changes`,
                'The rest could not be saved: '
                + commonFunctions.parseGraphQLError(err.message)
                + ' What already saved has been kept; pressing Save again sends only the'
                + ' remainder.')
            // Still refresh: part of the record moved, so the list and gauge are stale.
            saved = true
        } else {
            notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
        }
    } finally {
        attestSaving.value = false
    }
    if (!saved) return
    // Refreshed OUTSIDE the write's try, and reported separately.
    //
    // forceRefresh, because the gauge only re-reads with the list and an attestation is
    // exactly what moves the number above the table -- without it the write succeeds and the
    // gauge stays stale, which reads as a failure.
    //
    // But a refresh failure is NOT a write failure. Inside the same try it would produce
    // "Saved" followed by "Error" for a write that landed perfectly, leaving the operator
    // unable to tell whether to redo it -- which is the exact ambiguity this screen exists to
    // remove. Say which half failed.
    try {
        if (attestTarget.value?.kind === 'vendored') await loadVendoredPanel()
        await loadSbomComponents(true)
        notify('success', 'Saved', 'Support attestation recorded.')
    } catch (err: any) {
        notify('warning', 'Saved, but not refreshed',
            'The attestation was recorded. The component list could not be reloaded, so the'
            + ' coverage figure above may be out of date until you refresh.')
    }
}

// Component overlay editor (FDAW-15 3.6): a third-party supplier and licence on a component
// row. Loaded when it opens, read-only with the sentence for a caller without organization
// write; the server's ORGANIZATION WRITE gate stays the authority.
const overlayModalOpen: Ref<boolean> = ref(false)
const overlayRow: Ref<any> = ref(null)
const overlayLoading: Ref<boolean> = ref(false)
const overlaySaving: Ref<boolean> = ref(false)
const overlayStored: Ref<StoredOverlay | null> = ref(null)
// FDAW-61 (3.2, 3.4): the rule overlay beside the manual one, and whether only the core document was served.
const overlayRuleOverlay: Ref<RuleOverlayView | null> = ref(null)
const overlayDegraded: Ref<boolean> = ref(false)
// FDAW-277 (FDAW-266 3.2.1): what the release's SBOM states for the component, shown beside the supplier and licence.
const overlayDocumentValues: Ref<DocumentValues | null> = ref(null)
const OVERLAY_CLASSIFICATION_SELECT_OPTIONS = OVERLAY_CLASSIFICATION_OPTIONS.map((o) => ({ ...o }))
const overlayForm: OverlayForm = reactive(overlayFormOf(null))
const overlayAccess = computed(() => overlayEditorAccess(canWriteOrg.value))
const overlayErrors: ComputedRef<string[]> = computed((): string[] => validateOverlay(overlayForm))
let overlayGen = 0

async function openOverlayEditor (row: any) {
    const gen = ++overlayGen
    overlayRow.value = row
    overlayStored.value = null
    overlayRuleOverlay.value = null
    overlayDegraded.value = false
    overlayDocumentValues.value = null
    Object.assign(overlayForm, overlayFormOf(null))
    overlayModalOpen.value = true
    overlayLoading.value = true
    try {
        const loaded = await loadComponentOverlay(graphqlClient as any, updatedRelease.value.uuid,
            row.component?.uuid || row.sbomComponentUuid)
        if (gen !== overlayGen) return
        overlayStored.value = loaded.overlay
        overlayRuleOverlay.value = loaded.ruleOverlay
        overlayDegraded.value = loaded.degraded
        overlayDocumentValues.value = loaded.documentValues
        Object.assign(overlayForm, overlayFormOf(loaded.overlay))
    } catch (err: any) {
        if (gen !== overlayGen) return
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
        overlayModalOpen.value = false
    } finally {
        if (gen === overlayGen) overlayLoading.value = false
    }
}

function cancelOverlayEditor () {
    overlayGen += 1
    overlayLoading.value = false
    overlayModalOpen.value = false
}

async function saveOverlay () {
    if (overlaySaving.value || overlayAccess.value.readOnly || overlayErrors.value.length
        || !overlaySendsAnything(overlayForm, overlayStored.value, overlayDegraded.value)) return
    overlaySaving.value = true
    const gen = overlayGen
    let saved = false
    try {
        const uuid = overlayRow.value.component?.uuid || overlayRow.value.sbomComponentUuid
        await saveComponentOverlay(graphqlClient as any,
            overlayVariables(uuid, overlayForm, overlayStored.value, overlayDegraded.value), overlayDegraded.value)
        // Only the editor this save came from: another row's editor opened meanwhile stays open.
        if (gen === overlayGen) overlayModalOpen.value = false
        saved = true
    } catch (err: any) {
        // The server's text as is: `licence invalid: ...`, the bounds, the supplier content rule.
        notify('error', 'Not saved', commonFunctions.parseGraphQLError(err.message))
    } finally {
        overlaySaving.value = false
    }
    if (!saved) return
    try {
        await loadSbomComponents(true)
        notify('success', 'Saved', 'Supplier and licence recorded.')
    } catch (err: any) {
        notify('warning', 'Saved, but not refreshed',
            'The supplier and licence were recorded. The component list could not be reloaded.')
    }
}

// "Software components without an identifier" (FDAW-15 3.6, FDAW-51 3.3): the keyless nodes of the
// release's merged SBOM. One releaseUnidentifiedComponents per SBOM tab open, refetched after
// every save; the rules (state tag, actions, identifier, copy source) are vendoredComponents.ts.
const vendoredRows: Ref<VendoredRow[]> = ref([])
const vendoredLoaded: Ref<boolean> = ref(false)
const vendoredLoading: Ref<boolean> = ref(false)
const vendoredError: Ref<string | null> = ref(null)
// The vendored table's collapse: opened by the draft card's Describe vendored code (FDAW-16 3.8).
const vendoredExpanded: Ref<string[]> = ref([])
let vendoredGen = 0
/** Each listed node with its actions, computed once per render rather than per button. */
const vendoredRowsView = computed(() => vendoredRows.value
    .map(v => ({ v, actions: vendoredRowActions(v, isWritable.value, canWriteOrg.value) })))

async function loadVendoredPanel () {
    if (!updatedRelease.value?.uuid) return
    const gen = ++vendoredGen
    vendoredLoading.value = true
    try {
        const rows = await loadUnidentifiedComponents(graphqlClient as any, updatedRelease.value.uuid)
        if (gen !== vendoredGen) return
        vendoredRows.value = rows
        vendoredError.value = null
        vendoredLoaded.value = true
    } catch (err: any) {
        if (gen === vendoredGen) vendoredError.value = commonFunctions.parseGraphQLError(err?.message || String(err))
    } finally {
        if (gen === vendoredGen) vendoredLoading.value = false
    }
}

function resetVendoredPanel () {
    vendoredGen += 1
    vendoredRows.value = []
    vendoredLoaded.value = false
    vendoredLoading.value = false
    vendoredError.value = null
}

const vendoredEditorOpen: Ref<boolean> = ref(false)
const vendoredEditorRow: Ref<VendoredRow | null> = ref(null)
const vendoredEditorLoading: Ref<boolean> = ref(false)
const vendoredEditorSaving: Ref<boolean> = ref(false)
const vendoredEditorSeed: Ref<VendoredEditorSeed | null> = ref(null)
const vendoredForm: VendoredDescribeForm = reactive(vendoredDescribeFormOf(null))
const vendoredCopyChoice: Ref<string | null> = ref(null)
const vendoredFormErrors: ComputedRef<string[]> = computed((): string[] => validateVendoredDescribe(vendoredForm))
const vendoredFormSends: ComputedRef<boolean> = computed(
    (): boolean => vendoredSendsAnything(vendoredForm, vendoredEditorSeed.value?.stored))
const vendoredCopyOptions = computed(() => (vendoredEditorSeed.value?.copySources ?? [])
    .map(c => ({ label: vendoredLabel(c), value: c.uuid })))
let vendoredEditorGen = 0

/** Describe: the identifier first; the copy sources only for an enabled editor (F-17). */
async function openVendoredDescribe (vrow: VendoredRow) {
    const gen = ++vendoredEditorGen
    vendoredEditorRow.value = vrow
    vendoredEditorSeed.value = null
    vendoredCopyChoice.value = null
    Object.assign(vendoredForm, vendoredDescribeFormOf(null))
    vendoredEditorOpen.value = true
    vendoredEditorLoading.value = true
    try {
        const seed = await loadVendoredEditorSeed(graphqlClient as any, updatedRelease.value.uuid, vrow, canWriteOrg.value)
        if (gen !== vendoredEditorGen) return
        // Seeded from the re-read description, never the panel's list copy.
        vendoredEditorSeed.value = seed
        Object.assign(vendoredForm, vendoredDescribeFormOf(seed.stored))
    } catch (err: any) {
        if (gen !== vendoredEditorGen) return
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
        vendoredEditorOpen.value = false
    } finally {
        if (gen === vendoredEditorGen) vendoredEditorLoading.value = false
    }
}

function cancelVendoredDescribe () {
    vendoredEditorGen += 1
    vendoredEditorLoading.value = false
    vendoredEditorOpen.value = false
}

function onVendoredCopyFrom (uuid: string | null) {
    vendoredCopyChoice.value = uuid
    const source = (vendoredEditorSeed.value?.copySources ?? []).find(c => c.uuid === uuid)
    if (source) copyVendoredDescription(vendoredForm, source)
}

async function saveVendoredDescription () {
    const vrow = vendoredEditorRow.value
    if (!vrow || vendoredEditorSaving.value || !canWriteOrg.value || vendoredFormErrors.value.length
        || !vendoredFormSends.value) return
    vendoredEditorSaving.value = true
    const gen = vendoredEditorGen
    let saved = false
    try {
        // The node's own name and version; the server mints the key, a copy is never an alias.
        await describeVendored(graphqlClient as any, describeVendoredVariables(updatedRelease.value.uuid, vrow,
            vendoredForm, vendoredEditorSeed.value?.stored))
        if (gen === vendoredEditorGen) vendoredEditorOpen.value = false
        saved = true
    } catch (err: any) {
        notify('error', 'Not saved', commonFunctions.parseGraphQLError(err.message))
    } finally {
        vendoredEditorSaving.value = false
    }
    if (saved) await loadVendoredPanel()
}

const vendoredRemoveOpen: Ref<boolean> = ref(false)
const vendoredRemoveRow: Ref<VendoredRow | null> = ref(null)
const vendoredRemoveReason: Ref<string> = ref('')
const vendoredRemoving: Ref<boolean> = ref(false)

function openVendoredRemove (vrow: VendoredRow) {
    vendoredRemoveRow.value = vrow
    vendoredRemoveReason.value = ''
    vendoredRemoveOpen.value = true
}

async function confirmVendoredRemove () {
    const vrow = vendoredRemoveRow.value
    if (!vrow || vendoredRemoving.value || !canWriteOrg.value || !vendoredRemoveReason.value.trim()) return
    vendoredRemoving.value = true
    let removed = false
    try {
        await removeVendored(graphqlClient as any, updatedRelease.value.uuid, vrow, vendoredRemoveReason.value)
        vendoredRemoveOpen.value = false
        removed = true
    } catch (err: any) {
        notify('error', 'Not removed', commonFunctions.parseGraphQLError(err.message))
    } finally {
        vendoredRemoving.value = false
    }
    if (removed) await loadVendoredPanel()
}

// Release-scoped support-disclosure gauge (FDA-Readiness-1).
//
// Sourced from sbomComponentSupportCoverage(orgUuid, releaseUuid) and NOTHING ELSE. In
// particular NOT from the component list's totalCount: the two are equal for the ALL filter
// by construction, which is exactly what makes deriving one from the other tempting and
// wrong. The gauge answers "how much of this release is disclosed"; the list total answers
// "how many rows match your current filter", and it moves when the operator touches a
// control. A gauge that shifted when someone typed in a search box would be reporting the
// filter, not the release.
const sbomCoverageState = useReleaseSupportCoverage(graphqlClient as any)
const sbomCoverage = sbomCoverageState.coverage
const sbomCoverageLoading = sbomCoverageState.loading
const sbomCoverageDisplay: ComputedRef<CoverageDisplay> = computed(
    (): CoverageDisplay => coverageDisplay(sbomCoverage.value, sbomCoverageState.error.value))

async function loadSbomCoverage () {
    await sbomCoverageState.load(
        updatedRelease.value?.orgDetails?.uuid, updatedRelease.value?.uuid)
}

async function ensureSbomGraphLoaded (forceRefresh: boolean = false) {
    if (sbomGraphLoaded.value && !forceRefresh) return
    if (!updatedRelease.value?.uuid) return
    const useNetworkOnly = forceRefresh || sbomGraphDirty.value
    sbomGraphLoading.value = true
    try {
        const resp = await graphqlClient.query({
            query: gql`
                query getReleaseSbomComponentsGraph($releaseUuid: ID!) {
                    getReleaseSbomComponents(releaseUuid: $releaseUuid) {
                        uuid
                        sbomComponentUuid
                        component {
                            uuid
                            canonicalPurl
                            type
                            group
                            name
                            version
                            isRoot
                        }
                        dependencies {
                            targetSbomComponentUuid
                            targetCanonicalPurl
                            relationshipType
                            target {
                                uuid
                                sbomComponentUuid
                                component { canonicalPurl name version }
                            }
                            declaringArtifacts {
                                artifact
                                sourceExactPurl
                                targetExactPurl
                            }
                        }
                        dependedOnBy {
                            uuid
                            sbomComponentUuid
                            component { canonicalPurl name version }
                        }
                    }
                }`,
            variables: { releaseUuid: updatedRelease.value.uuid },
            fetchPolicy: useNetworkOnly ? 'network-only' : 'cache-first'
        })
        const rows: any[] = (resp.data as any).getReleaseSbomComponents || []
        const byUuid: Record<string, any> = {}
        rows.forEach((r: any) => { byUuid[r.uuid] = r })
        sbomGraphByUuid.value = byUuid
        sbomGraphLoaded.value = true
        sbomGraphDirty.value = false
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    } finally {
        sbomGraphLoading.value = false
    }
}

function openSbomComponentGraph (row: any) {
    if (!updatedRelease.value?.uuid || !row) return
    // The path param is the canonical sbom_components.uuid — stable across the
    // list / graph / per-component resolvers regardless of release type.
    const sbomComponentUuid = row.sbomComponentUuid || row.component?.uuid
    if (!sbomComponentUuid) return
    const href = router.resolve({
        name: 'SbomComponentGraph',
        params: { releaseUuid: updatedRelease.value.uuid, sbomComponentUuid }
    }).href
    window.open(href, '_blank')
}

function openSbomComponentGraphByPurl (purl: string) {
    if (!updatedRelease.value?.uuid) return
    const href = router.resolve({
        name: 'SbomComponentGraph',
        params: { releaseUuid: updatedRelease.value.uuid },
        query: {
            purl,
            org: updatedRelease.value.orgDetails?.uuid || ''
        }
    }).href
    window.open(href, '_blank')
}

/**
 * The support badge for a component, or null when it is not flagged.
 *
 * The mapping, the fail-loud path for an unrecognised status, and the flagged-verdict set
 * all live in utils/supportStatusTag.ts so they can be tested -- see
 * supportStatusTag.spec.ts. The rendering stays here because it needs naive-ui.
 */
function deviceRiskBadge (c: any): any {
    if (!isDeviceRiskFlagged(c.deviceSupportRisk)) return null
    return h(NTooltip, { trigger: 'hover', placement: 'left', style: 'max-width: 420px;' }, {
        trigger: () => h(NTag, { size: 'small', type: 'error', round: true, bordered: true },
            () => DEVICE_RISK_LABEL[c.deviceSupportRisk]),
        default: () => h('div', { style: 'font-size: 12px;' }, [
            h('div', { style: 'font-weight: 600; margin-bottom: 4px;' }, 'Outlived by this device'),
            h('div', DEVICE_RISK_DETAIL[c.deviceSupportRisk]),
            h('div', { style: 'margin-top: 4px;' },
                'Disclose and address it, or plan a replacement before the device ships.')
        ])
    })
}

// The Findings and Safety columns (SAFE-71) follow Support; their rules and cells are in
// utils/sbomComponentColumns.ts and sbomComponentColumnsRender.ts.
function findingsHref (row: any): string | null {
    const loc = sbomComponentGraphRoute(updatedRelease.value?.uuid, row)
    return loc ? router.resolve(loc).href : null
}

const sbomComponentsTableFields: ComputedRef<DataTableColumns<any>> = computed((): DataTableColumns<any> => [
    {
        key: 'name',
        title: 'Name',
        sorter: (a: any, b: any) => (a.component?.name || '').localeCompare(b.component?.name || ''),
        render: (row: any) => {
            const c = row.component || {}
            const els: any[] = [h('span', c.name || '—')]
            if (c.isRoot) els.push(h(NTag, { size: 'tiny', type: 'info', round: true, style: 'margin-left: 6px;' }, () => 'root'))
            return h('div', els)
        }
    },
    {
        key: 'version',
        title: 'Version',
        render: (row: any) => row.component?.version || '—'
    },
    {
        key: 'group',
        title: 'Group',
        render: (row: any) => row.component?.group || ''
    },
    {
        key: 'type',
        title: 'Type',
        sorter: (a: any, b: any) => (a.component?.type || '').localeCompare(b.component?.type || ''),
        render: (row: any) => row.component?.type || ''
    },
    {
        key: 'purl',
        title: 'Canonical purl',
        render: (row: any) => h('span', { style: 'word-break: break-all; font-family: monospace; font-size: 12px;' }, row.component?.canonicalPurl || '')
    },
    {
        key: 'support',
        title: 'Support',
        sorter: (a: any, b: any) => (a.component?.supportStatus || '').localeCompare(b.component?.supportStatus || ''),
        // The cell's rules are supportCellOf's (utils/supportCell.ts) and its rendering is
        // renderSupportCell's (utils/supportCellRender.ts), so both are tested; the device-risk
        // badge stays here with its tooltip and is passed in.
        render: (row: any) => {
            const c = row.component || {}
            return renderSupportCell(c, deviceRiskBadge(c))
        }
    },
    ...sbomExtraColumns({ extended: sbomPaging.extended.value, safetyReadable: sbomPaging.safetyReadable.value, findingsHref }),
    {
        key: 'artifacts',
        title: 'Artifacts',
        render: (row: any) => {
            const list: any[] = row.artifactParticipations || []
            if (!list.length) return h('span', '0')
            const tooltipContent = h('ul', { style: 'margin: 0; padding-left: 18px;' },
                list.map((p: any) => h('li', { style: 'word-break: break-all;' }, [
                    h('div', `artifact: ${p.artifact}`),
                    p.exactPurls && p.exactPurls.length ? h('div', { style: 'font-size: 11px; color: pink;' }, `purls: ${p.exactPurls.join(', ')}`) : null
                ]))
            )
            return h(NTooltip, {
                trigger: 'hover',
                contentStyle: 'max-width: 700px; white-space: normal; word-break: break-word;'
            }, {
                trigger: () => h('span', { class: 'clickable', style: 'text-decoration: underline dotted;' }, String(list.length)),
                default: () => tooltipContent
            })
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            const els: any[] = [h(NButton, { size: 'small', onClick: () => openSbomComponentGraph(row) }, () => 'View graph')]
            // Root components are the release's own coordinate, never a third-party
            // dependency to disclose -- the server skips them and the gauge excludes them,
            // so offering the action would be offering a no-op.
            if (isWritable.value && !row.component?.isRoot) {
                els.push(h(NButton, { size: 'small', type: 'primary', ghost: true,
                    onClick: () => openAttestForm(row) }, () => 'Attest'))
            }
            // Supplier and licence under the Attest condition (FDAW-51 3.3.2): a root's are declared
            // on the component and a reader is offered neither; a product-scoped writer opens it
            // read-only with the sentence.
            if (isWritable.value && !row.component?.isRoot) {
                els.push(h(NButton, { size: 'small', ghost: true, 'data-testid': 'overlay-edit',
                    onClick: () => openOverlayEditor(row) }, () => 'Supplier and licence'))
            }
            return h('div', { style: 'display: flex; gap: 6px;' }, els)
        }
    }
])

// Tree view (Dependency-Track-style horizontal tree). Renders from root components
// outward, lazily expanded per node. Cycles in the dependency graph are detected via
// an ancestors set passed down through recursion and rendered as a leaf with a marker.
const sbomViewMode: Ref<'list' | 'tree' | 'gaps'> = ref('list')
// FDAW-22: the Gaps view's tab; a readiness row sets it before switching to the view
const sbomGapsFact: Ref<SupportGapFact> = ref('SUPPORT_DATA')
// FDAW-536: the Gaps tab the bulk dialog's Support-half link opens (set by the readiness verb, cleared by every open)
const bulkGapsFact: Ref<SupportGapFact | null> = ref(null)

/** FDAW-22 3.6 item 3a: the List view under one gap group. */
function onGapShowComponents (fact: SupportGapFact, group: SupportGapGroup, filter: SupportGapFilterInput) {
    sbomPaging.showGap(filter, attestationOf(fact, group), chipLabel(fact, group))
    sbomViewMode.value = 'list'
}

function clearSbomGap () {
    sbomPaging.clearGap()
}

/** The bulk dialog's half with the group's selector, so its own count, needs list and confirm texts run as today. */
/** FDAW-536: the bulk dialog writes one answer for all it selects; this leaves it for the per-component Gaps view. */
async function openGapsFromBulk () {
    bulkModalOpen.value = false
    sbomGapsFact.value = bulkGapsFact.value ?? 'SUPPORT_DATA'
    sbomViewMode.value = 'gaps'
    await goToSbomComponents()
}

function onGapOpenBulk (half: 'support' | 'supplier', selector: { form: 'TYPE' | 'NAMESPACE', type: string, namespace: string }) {
    openBulkAttest(half)
    const target = half === 'supplier' ? bulkSupplierSelector : bulkSelector
    Object.assign(target, { form: selector.form, type: selector.type, namespace: selector.namespace })
}

function onGapOpenRule (prefill: RulePrefill | null) {
    const org = updatedRelease.value?.org || updatedRelease.value?.orgDetails?.uuid
    if (org) router.push(ruleRouteOf(org, prefill))
}
const expandedTreeNodes: Ref<Set<string>> = ref(new Set())

const sbomTreeRoots: ComputedRef<any[]> = computed((): any[] => {
    if (!sbomGraphLoaded.value) return []
    const all = Object.values(sbomGraphByUuid.value)
    const declared = all.filter((r: any) => r.component?.isRoot)
    if (declared.length) return declared
    // Fallback: derive roots from the forward-edge graph. dependedOnBy isn't always
    // populated symmetrically, so we scan every row's dependencies and treat anything
    // that's never a target as a root.
    const referencedAsTarget = new Set<string>()
    all.forEach((r: any) => {
        (r.dependencies || []).forEach((d: any) => {
            if (d.target?.uuid) referencedAsTarget.add(d.target.uuid)
        })
    })
    const orphans = all.filter((r: any) => !referencedAsTarget.has(r.uuid))
    return orphans.length ? orphans : all
})

async function handleSbomViewModeChange (mode: 'list' | 'tree' | 'gaps') {
    sbomViewMode.value = mode
    if (mode === 'tree') {
        await ensureSbomGraphLoaded()
        if (expandedTreeNodes.value.size === 0) {
            const next = new Set<string>()
            sbomTreeRoots.value.forEach((r: any) => next.add(r.uuid))
            expandedTreeNodes.value = next
        }
    }
}

function toggleTreeNode (uuid: string) {
    const next = new Set(expandedTreeNodes.value)
    if (next.has(uuid)) next.delete(uuid)
    else next.add(uuid)
    expandedTreeNodes.value = next
}

function expandAllTreeNodes () {
    const next = new Set<string>()
    Object.keys(sbomGraphByUuid.value).forEach(u => next.add(u))
    expandedTreeNodes.value = next
}

function collapseAllTreeNodes () {
    expandedTreeNodes.value = new Set()
}

function nodeLabel (row: any): string {
    const c = row?.component
    if (!c) return row?.uuid || '—'
    return c.canonicalPurl || `${c.name || ''}${c.version ? '@' + c.version : ''}` || row.uuid
}

function renderTreeNode (uuid: string, ancestors: Set<string>): any {
    const row = sbomGraphByUuid.value[uuid]
    if (!row) return null
    const isCycle = ancestors.has(uuid)
    const deps: any[] = isCycle ? [] : (row.dependencies || [])
    const expanded = expandedTreeNodes.value.has(uuid)
    const hasChildren = deps.length > 0
    const childAncestors = new Set(ancestors)
    childAncestors.add(uuid)

    const expanderClass = ['sbom-tree-expander']
    if (!hasChildren) expanderClass.push('is-leaf')
    const expanderLabel = !hasChildren ? '·' : (expanded ? '−' : '+')

    const boxClasses = ['sbom-tree-box']
    if (row.component?.isRoot) boxClasses.push('is-root')
    if (isCycle) boxClasses.push('is-cycle')

    const boxChildren: any[] = [nodeLabel(row)]
    if (isCycle) boxChildren.push(h('span', { class: 'sbom-tree-cycle-marker', title: 'Cycle — this component appears earlier in the path' }, '↻'))

    const selfRow = h('div', { class: 'sbom-tree-self' }, [
        h('span', { class: boxClasses.join(' '), onClick: () => openSbomComponentGraph(row), title: 'Open component details' }, boxChildren),
        h('button', {
            class: expanderClass.join(' '),
            disabled: !hasChildren,
            onClick: hasChildren ? () => toggleTreeNode(uuid) : undefined
        }, expanderLabel)
    ])

    const childrenList = (expanded && hasChildren) ? h('div', { class: 'sbom-tree-children' },
        deps.map((d: any) => {
            const targetUuid = d.target?.uuid
            if (!targetUuid) {
                return h('div', { class: 'sbom-tree-item' }, [
                    h('div', { class: 'sbom-tree-self' }, [
                        h('span', { class: 'sbom-tree-box is-orphan', title: 'Target not present in this release\'s SBOM rows' },
                            d.targetCanonicalPurl || '(unknown)')
                    ])
                ])
            }
            return h('div', { class: 'sbom-tree-item' }, [renderTreeNode(targetUuid, childAncestors)])
        }).filter(Boolean)
    ) : null

    return h('div', { class: 'sbom-tree-node' }, [selfRow, childrenList].filter(Boolean))
}

const SbomTreeView = () => h('div', { class: 'sbom-tree-root' },
    sbomTreeRoots.value.map((r: any) => h('div', { class: 'sbom-tree-item is-root-item', key: r.uuid }, [renderTreeNode(r.uuid, new Set())]))
)

// DTrack integration is org-wide, fetched once on mount. Drives the per-artifact
// DTrack status pill so we can show "Not configured" instead of a misleading
// "Pending" when the org never wired the integration up.
const dtrackConfigured: Ref<boolean> = ref(false)
// FDAW-526: the org's stored Dependency-Track key refusal (organization read), read once per page load with the
// integration list; null when none is stored, the reader lacks organization read or the backend predates it.
const dtrackKeyState: Ref<DtrackKeyState | null> = ref(null)
async function loadDtrackKeyState (orgUuid: string) {
    try {
        const resp = await graphqlClient.query({
            query: gql`
                query dependencyTrackKeyState($org: ID!) {
                    dependencyTrackKeyState(org: $org) { rejected httpStatus rejectedAt during message scanMessage }
                }`,
            variables: { org: orgUuid },
            fetchPolicy: 'network-only'
        })
        dtrackKeyState.value = resp.data?.dependencyTrackKeyState ?? null
    } catch (err) {
        // Non-fatal: without the key state the pills read as before.
        dtrackKeyState.value = null
        console.error('Could not load the Dependency-Track key state', err)
    }
}
async function loadDtrackConfigured () {
    const orgUuid = release.value?.orgDetails?.uuid || release.value?.org
    if (!orgUuid) return
    try {
        const resp = await graphqlClient.query({
            query: gql`
                query configuredBaseIntegrations($org: ID!) {
                    configuredBaseIntegrations(org: $org)
                }`,
            variables: { org: orgUuid },
            fetchPolicy: 'cache-first'
        })
        const list: string[] = resp.data?.configuredBaseIntegrations || []
        dtrackConfigured.value = list.includes('DEPENDENCYTRACK')
        if (dtrackConfigured.value) await loadDtrackKeyState(orgUuid)
    } catch (err) {
        // Non-fatal: integration list query failure shouldn't break the page.
        console.error('Could not load configured integrations', err)
    }
}
// FDAW-540: whether the org's SBOMs wait for BEAR that is not set up (organization read); null when unknown.
const bearHold: Ref<boolean | null> = ref(null)
async function loadBearHold () {
    const orgUuid = release.value?.orgDetails?.uuid || release.value?.org
    bearHold.value = orgUuid ? await loadEnrichmentWaitsForBear(orgUuid) : null
}

// Drives the header circles vs. "Scan pending"/"Enriching"/"DTrack pending"
// badge: ready means firstScanned is set and no per-artifact stage is mid-flight.
const releaseScanStatus = computed(() => getReleaseScanStatus(updatedRelease.value, dtrackConfigured.value, dtrackKeyState.value, bearHold.value))
// FDAW-540: the alert above the Artifacts table, over the same artifact set the badge reads.
const showBearHold = computed(() => waitsForBear(collectArtifactsForStatus(updatedRelease.value), bearHold.value))

// Background poll while either the per-release SBOM reconcile or any artifact
// is still pending — keeps the status pills live without forcing the user to
// refresh manually. Cleared on unmount and once everything is settled.
let statusPollHandle: ReturnType<typeof setInterval> | null = null
function ensureStatusPolling () {
    if (statusPollHandle) return
    statusPollHandle = setInterval(async () => {
        if (!hasPendingStatuses()) {
            stopStatusPolling()
            return
        }
        try {
            await fetchRelease()
        } catch (err) {
            console.error('Status poll fetch failed', err)
        }
    }, 30_000)
}
function stopStatusPolling () {
    if (statusPollHandle) {
        clearInterval(statusPollHandle)
        statusPollHandle = null
    }
}
function hasPendingStatuses (): boolean {
    if (release.value?.sbomReconcilePending) return true
    // Same component-scoped artifact set as the badge — polling must not
    // spin forever on another component's SCE artifact that this release
    // neither displays nor waits on.
    const allArtifacts: any[] = collectArtifactsForStatus(release.value)
    return allArtifacts.some((a: any) => {
        if (!a) return false
        if (a.enrichmentStatus === 'PENDING') return true
        // A document's own file is never submitted, so it is not waited on (R2); its enrichment still is, above.
        if (a.type === 'BOM' && dtrackConfigured.value && !a.metrics?.dependencyTrackFullUri && !a.metrics?.dtrackSubmissionFailed && !a.metrics?.notScannable && !ownFileNotScanned(a, release.value?.componentDetails)) return true
        return false
    })
}
watch(release, () => {
    if (hasPendingStatuses()) {
        ensureStatusPolling()
    } else {
        stopStatusPolling()
    }
}, { deep: true })

const approvalPending: Ref<boolean> = ref(false)
const bomExportPending: Ref<boolean> = ref(false)
const refreshPending: Ref<boolean> = ref(false)

async function lifecycleChange(newLifecycle: string) {
    approvalPending.value = true
    updatedRelease.value.lifecycle = newLifecycle
    try {
        const updRelease = await store.dispatch('updateReleaseLifecycle', updatedRelease.value)
        release.value = deepCopyRelease(updRelease)
        updatedRelease.value = deepCopyRelease(updRelease)
        notify('success', 'Saved', 'Lifecycle updated.')
    } catch (error: any) {
        console.error(error)
        // The backend refuses a promotion that an action guard governs, and the message names the
        // guard that stopped it -- which is the whole point of the refusal, so show it rather
        // than a generic failure. Falls back to the generic wording when there is no message.
        const message = commonFunctions.extractGraphQLErrorMessage(error)
        notify('error', 'Error', message === 'Unknown error' ? 'Error updating release lifecycle.' : message)
        updatedRelease.value = deepCopyRelease(release.value)
    }
    approvalPending.value = false
}

async function save() {
    if (release.value.lifecycle === 'DRAFT' || updatedRelease.value.lifecycle === 'DRAFT') {
        try {
            await store.dispatch('updateRelease', updatedRelease.value)
            await fetchRelease()
            notify('success', 'Saved', 'Release saved.')
        } catch (err: any) {
            updatedRelease.value = deepCopyRelease(release.value)
            Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
            console.error(err)
        }
    } else if (release.value.notes !== updatedRelease.value.notes ||
        commonFunctions.stableStringify(release.value.tags) !== commonFunctions.stableStringify(updatedRelease.value.tags)) {
        try {
            await store.dispatch('updateReleaseTagsMeta', updatedRelease.value)
            await fetchRelease()
            notify('success', 'Saved', 'Release saved.')
        } catch (err: any) {
            updatedRelease.value = deepCopyRelease(release.value)
            Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
            console.error(err)
        }
    } else {
        updatedRelease.value = deepCopyRelease(release.value)
        notify('error', 'Cannot update release!', 'Only releases in DRAFT Lifecycle state may be updated.')
    }
    
}
function renderIcon (icon: Component) {
    return () => h(NIcon, null, () => h(icon))
}

// Components
const showAddComponentReleaseModal: Ref<boolean> = ref(false)

async function addComponentRelease (rlz: any) {
    if (!updatedRelease.value.parentReleases || !updatedRelease.value.parentReleases.length) {
        updatedRelease.value.parentReleases = []
    }
    updatedRelease.value.parentReleases.push({
        release: rlz.uuid
    })
    showAddComponentReleaseModal.value=false
    await save()
}

function deleteComponentRelease (uuid: string) {
    updatedRelease.value.parentReleases = updatedRelease.value.parentReleases.filter((r: any) => (r.release !== uuid))
    save()
}

function releaseUpdated (updProps: any) {
    let rlzToUpdate = updatedRelease.value.parentReleases.find((r: any) => (r.release === updProps.source))
    if (rlzToUpdate && updProps.target) {
        let indexToUpdate = updatedRelease.value.parentReleases.findIndex((r: any) => (r.release === updProps.source))
        rlzToUpdate.release = updProps.target
        updatedRelease.value.parentReleases.splice(indexToUpdate, 1, rlzToUpdate)
        save()
    }
}

function linkifyCommit(uri: string, commit: string){
    return commonFunctions.linkifyCommit(uri, commit)
}
function dateDisplay(date: any){
    return commonFunctions.dateDisplay(date)
}
const showReleaseAddProducesSce: Ref<boolean> = ref(false)
async function updateSce (value: any) {
    // fetch vcs repo
    const sce = store.getters.sourceCodeEntryById(value)
    let vcs = store.getters.vcsRepoById(sce.vcs)
    if (!vcs) {
        vcs = await store.dispatch('fetchVcsRepo', release.value.branchDetails.vcs)
    }
    updatedRelease.value.sourceCodeEntry = value
    showReleaseAddProducesSce.value = false
    save()
}

const showReleaseAddProducesArtifactModal: Ref<boolean> = ref(false)
const showSCEAddArtifactModal: Ref<boolean> = ref(false)
const sceAddArtifactSceId: Ref<string> = ref('')
const showDeliverableAddArtifactModal: Ref<boolean> = ref(false)
const showAddNewBomVersionModal: Ref<boolean> = ref(false)
const deliverableAddArtifactSceId: Ref<string> = ref('')
const showReleaseAddDeliverableModal: Ref<boolean> = ref(false)
const addNewBomBelongsTo: Ref<string> = ref('')
const artifactToUpdate: Ref<any> = ref({})
const showDownloadArtifactModal: Ref<boolean> = ref(false)
const selectedArtifactForDownload: Ref<any> = ref({})
const downloadType: Ref<string> = ref('DOWNLOAD')
const artifactVersionHistory: Ref<any[]> = ref([])
const selectedVersionForDownload: Ref<string|null> = ref(null)

const artifactVersionOptions = computed(() => {
    const allVersions = [...artifactVersionHistory.value];
    const cur = selectedArtifactForDownload.value;
    if (cur && cur.uuid) {
        const alreadyInHistory = allVersions.some(
            (a: any) => a.uuid === cur.uuid && (a.version || '') === (cur.version || '')
        );
        if (!alreadyInHistory) allVersions.push(cur);
    }
    const latestKey = cur && cur.uuid ? `${cur.uuid}::${cur.version || ''}` : '';
    const opts = allVersions.map((a) => {
        const version = a.version ? `v${a.version}` : a.uuid;
        const date = a.createdDate ? new Date(a.createdDate).toLocaleString('en-CA') : '';
        let label = date ? `${version} (${date})` : version;
        const key = `${a.uuid}::${a.version || ''}`;
        if (key === latestKey) label += ' (latest)';
        return { label, value: key };
    });
    opts.sort((a, b) => (a.label.endsWith(' (latest)') ? -1 : 1));
    return opts;
});

async function fetchArtifactVersionHistory(artifactUuid: string) {
    try {
        const response = await graphqlClient.query({
            query: gql`
        query ArtifactVersionHistory($artifactUuid: ID!) {
          artifactVersionHistory(artifactUuid: $artifactUuid) {
            uuid
            version
            createdDate
            tags { key value removable }
          }
        }
      `,
            variables: { artifactUuid },
            fetchPolicy: 'no-cache',
        })
        artifactVersionHistory.value = response.data.artifactVersionHistory || []
    } catch (e) {
        artifactVersionHistory.value = []
    }
}

function openDownloadArtifactModal(artifact: any) {
    selectedArtifactForDownload.value = artifact
    downloadType.value = artifact.type === 'BOM' ? 'DOWNLOAD' : 'RAW_DOWNLOAD'
    showDownloadArtifactModal.value = true
    selectedVersionForDownload.value = `${artifact.uuid}::${artifact.version || ''}`
    fetchArtifactVersionHistory(artifact.uuid)
}

function executeDownload() {
    // Use composite key for selection
    const originalArtifact = selectedArtifactForDownload.value;
    let artifact = originalArtifact;
    let version = artifact.version;

    if (selectedVersionForDownload.value) {
        const [selUuid, selVersion] = selectedVersionForDownload.value.split('::');
        // Try to find in history first
        const versionArtifact = artifactVersionHistory.value.find(
            (a: any) => `${a.uuid}::${a.version || ''}` === selectedVersionForDownload.value
        );
        if (versionArtifact) {
            // Merge original artifact props (type, bomFormat, specVersion) with version artifact
            artifact = {
                ...versionArtifact,
                type: originalArtifact.type,
                bomFormat: originalArtifact.bomFormat,
                specVersion: originalArtifact.specVersion
            };
            version = versionArtifact.version;
        } else if (selUuid === artifact.uuid && selVersion === (artifact.version || '')) {
            // fallback to current
            version = artifact.version;
        } else {
            // fallback: unknown version, just pass uuid
            version = selVersion;
        }
    }

    if (downloadType.value === 'DOWNLOAD') {
        downloadArtifact(artifact, false, version);
    } else if (downloadType.value === 'RAW_DOWNLOAD') {
        downloadArtifact(artifact, true, version);
    }
    showDownloadArtifactModal.value = false;
    notify('info', 'Processing Download', `Your artifact (version ${version}) is being downloaded...`);
}


// Detailed vulnerabilities modal
const showDetailedVulnerabilitiesModal: Ref<boolean> = ref(false)
const detailedVulnerabilitiesData: Ref<any[]> = ref([])
const loadingVulnerabilities: Ref<boolean> = ref(false)

// Per-modal context for Dependency-Track linking (same as BranchView)
const currentReleaseArtifacts: Ref<any[]> = ref([])
const currentReleaseOrgUuid: Ref<string> = ref('')
const currentDtrackProjectUuids: Ref<string[]> = ref([])
const currentArtifactDisplayId: Ref<string> = ref('')
const currentSeverityFilter: Ref<string> = ref('')
const currentTypeFilter: Ref<string | string[]> = ref('')
const currentKevOnly: Ref<boolean> = ref(false)
const currentShowSuppressed: Ref<boolean> = ref(false)
// FDAW-169 3.5: the findings a readiness row names; set by both openers on every call, so they never leak
const currentFindingKeys: Ref<string[]> = ref([])
const currentFindingKeysTruncated: Ref<boolean> = ref(false)
const currentSortKey: Ref<FindingSortKey> = ref('severity')

// Release header pills from the read-time risk summary; absent (no pill) when
// the backend does not serve the summary or no open finding is scored.
const cvssPill = computed(() => cvssPillOf(updatedRelease.value?.metrics?.riskSummary))
const epssPill = computed(() => epssPillOf(updatedRelease.value?.metrics?.riskSummary))
const cvssPillColor = computed(() => {
    const maxCvss = updatedRelease.value?.metrics?.riskSummary?.maxCvss
    if (maxCvss == null) return constants.VulnerabilityColors.UNASSIGNED
    const band = cvssBandOf(maxCvss)
    return band === 'NONE' ? constants.VulnerabilityColors.UNASSIGNED : constants.VulnerabilityColors[band]
})

async function viewDetailedVulnerabilitiesForRelease(releaseUuid: string, severityFilter: string = '', typeFilter: string | string[] = '',
    opening: { sortKey?: FindingSortKey, kevOnly?: boolean, showSuppressed?: boolean, findingKeys?: string[],
        findingKeysTruncated?: boolean } = {}) {
    loadingVulnerabilities.value = true
    showDetailedVulnerabilitiesModal.value = true
    currentArtifactDisplayId.value = '' // Clear artifact display ID for release view
    currentSeverityFilter.value = severityFilter
    currentTypeFilter.value = typeFilter
    currentKevOnly.value = !!opening.kevOnly
    currentShowSuppressed.value = !!opening.showSuppressed
    currentFindingKeys.value = opening.findingKeys || []
    currentFindingKeysTruncated.value = !!opening.findingKeysTruncated
    currentSortKey.value = opening.sortKey || 'severity'
    
    try {
        const releaseData = await ReleaseVulnerabilityService.fetchReleaseVulnerabilityData(
            releaseUuid,
            release.value.org
        )

        // Update reactive values with the processed data (same as BranchView)
        currentReleaseArtifacts.value = releaseData.artifacts
        currentReleaseOrgUuid.value = releaseData.orgUuid
        currentDtrackProjectUuids.value = releaseData.dtrackProjectUuids
        detailedVulnerabilitiesData.value = releaseData.vulnerabilityData
    } catch (error) {
        console.error('Error fetching release details:', error)
        notify('error', 'Error', 'Failed to load vulnerability details for release')
    } finally {
        loadingVulnerabilities.value = false
    }
}

async function viewDetailedVulnerabilities(artifactUuid: string, dependencyTrackProject: string, severityFilter: string = '', typeFilter: string | string[] = '') {
    // Scan all artifacts from the current release context and filter by uuid
    currentReleaseArtifacts.value = artifacts.value.filter((a: any) => a?.uuid === artifactUuid)
    showDetailedVulnerabilitiesModal.value = true
    currentDtrackProjectUuids.value = [dependencyTrackProject]
    currentReleaseOrgUuid.value = release.value.org
    currentSeverityFilter.value = severityFilter
    currentTypeFilter.value = typeFilter
    currentKevOnly.value = false
    currentShowSuppressed.value = false
    currentFindingKeys.value = []
    currentFindingKeysTruncated.value = false
    currentSortKey.value = 'severity'
    loadingVulnerabilities.value = true

    try {
        const findings = await ReleaseVulnerabilityService.fetchArtifactFindings(artifactUuid)
        if (findings) {
            detailedVulnerabilitiesData.value = findings.vulnerabilityData
            currentArtifactDisplayId.value = findings.displayIdentifier
        }
    } catch (error) {
        console.error('Error fetching artifact details:', error)
        notify('error', 'Error', 'Failed to load vulnerability details')
    } finally {
        loadingVulnerabilities.value = false
    }
}

async function handleRefreshVulnerabilityData() {
    // Check if we are in artifact view or release view
    if (currentArtifactDisplayId.value) {
        // We are in artifact view
        // Need artifact UUID and dependency track project UUID
        if (currentReleaseArtifacts.value && currentReleaseArtifacts.value.length > 0) {
            const artifactUuid = currentReleaseArtifacts.value[0].uuid
            const projectUuid = currentDtrackProjectUuids.value && currentDtrackProjectUuids.value.length > 0 
                ? currentDtrackProjectUuids.value[0] 
                : ''
            
            if (artifactUuid && projectUuid) {
                loadingVulnerabilities.value = true
                // Add a 5 second delay to allow backend to process changes
                setTimeout(async () => {
                    // We need to call this to refresh the data
                    // But wait, calling it sets showDetailedVulnerabilitiesModal to true, which is already true.
                    // This is fine, it just re-fetches.
                    await viewDetailedVulnerabilities(artifactUuid, projectUuid)
                }, 3000)
            }
        }
    } else {
        // We are in release view
        if (releaseUuid.value) {
            loadingVulnerabilities.value = true
            // Add a 5 second delay to allow backend to process changes
            setTimeout(async () => {
                await viewDetailedVulnerabilitiesForRelease(releaseUuid.value)
            }, 3000)
        }
    }
}

async function addArtifact () {
    await fetchRelease()
    showReleaseAddProducesArtifactModal.value = false
    showSCEAddArtifactModal.value = false
    showDeliverableAddArtifactModal.value = false
    showReleaseAddDeliverableModal.value = false
    showAddNewBomVersionModal.value = false

}

function setArtifactBelongsTo (art: any, belongsTo: string, belongsToId?: string,  belongsToUUID?: string) {
    const adc = commonFunctions.deepCopy(art)
    adc.belongsTo = belongsTo
    adc.belongsToId = belongsToId
    adc.belongsToUUID = belongsToUUID
    return adc
}

// Never folded into the artifacts computed below: generated documents are not inventory.
const generatedArtifacts: ComputedRef<any[]> = computed((): any[] =>
    generatedArtifactRows(syntheticArtifactDetails.value, syntheticArtifactsRelease.value))

const artifacts: ComputedRef<any> = computed((): any => {
    let artifacts: any[] = []

    if (updatedRelease.value) {
        if(updatedRelease.value.artifactDetails && updatedRelease.value.artifactDetails.length) {
            artifacts.push.apply(artifacts, updatedRelease.value.artifactDetails.map((ad: any) => setArtifactBelongsTo(ad, 'Release', '', updatedRelease.value.uuid)))
        }
        if(updatedRelease.value.sourceCodeEntryDetails && updatedRelease.value.sourceCodeEntryDetails.artifactDetails && updatedRelease.value.sourceCodeEntryDetails.artifactDetails.length) {
            const cursce = updatedRelease.value.sourceCodeEntryDetails
            // SCEs are canonical per (vcs, commit) and can be shared by several
            // components; per-component artifacts are tagged with the attaching
            // component's uuid. Commit-scoped artifacts (signatures / signed
            // payloads -- properties of the commit, not of any one component)
            // are shown on every release referencing the SCE: new backend data
            // tags them with a null componentUuid, and the type check covers
            // rows written before that convention existed.
            const commitScopedTypes = ['SIGNATURE', 'SIGNED_PAYLOAD']
            artifacts.push.apply(artifacts,
                updatedRelease.value.sourceCodeEntryDetails.artifactDetails
                    .filter((ad: any) => !ad.componentUuid
                        || ad.componentUuid === updatedRelease.value.componentDetails.uuid
                        || commitScopedTypes.includes(ad.type))
                    .map((ad: any) => setArtifactBelongsTo(ad, 'Source Code Entry', '', cursce.uuid)))
        }
        
        updatedRelease.value.variantDetails.forEach ((vd: any) => {
            if (vd.outboundDeliverableDetails && vd.outboundDeliverableDetails.length) {
                vd.outboundDeliverableDetails.forEach ((odd: any) => {
                    if (odd.artifactDetails && odd.artifactDetails.length) {
                        artifacts.push.apply(artifacts, odd.artifactDetails.map((ad: any) => setArtifactBelongsTo(ad, 'Deliverable', odd.displayIdentifier, odd.uuid)))
                    }
                })
            }
        })

        if(updatedRelease.value.inboundDeliverableDetails && updatedRelease.value.inboundDeliverableDetails.length) {
            updatedRelease.value.inboundDeliverableDetails.forEach ((id: any) => {
                if (id.artifactDetails && id.artifactDetails.length) {
                    artifacts.push.apply(artifacts, id.artifactDetails.map((ad: any) => setArtifactBelongsTo(ad, 'Deliverable', id.displayIdentifier, id.uuid)))
                }
            })
        }
        // The rows are copies: mark a document's own file that nothing scans (R2), for the Status column and the icons.
        for (const ad of artifacts) ad.fileNotScanned = ownFileNotScanned(ad, updatedRelease.value.componentDetails)
    }
    
    return artifacts
})

const underlyingReleaseArtifacts: ComputedRef<any> = computed((): any => {
    let underlyingArtifacts: any[] = []
    
    if (updatedRelease.value && updatedRelease.value.componentDetails && updatedRelease.value.componentDetails.type === 'PRODUCT' && underlyingParentReleases.value.length) {
        const collectArtifactsFromRelease = (release: any, componentName: string, releaseVersion: string) => {
            const artifacts: any[] = []
            
            if (release.artifactDetails && release.artifactDetails.length) {
                artifacts.push.apply(artifacts, release.artifactDetails.map((ad: any) => setArtifactBelongsTo(ad, `Component: ${componentName}`, releaseVersion, release.uuid)))
            }
            
            if (release.sourceCodeEntryDetails && release.sourceCodeEntryDetails.artifactDetails && release.sourceCodeEntryDetails.artifactDetails.length) {
                artifacts.push.apply(artifacts, release.sourceCodeEntryDetails.artifactDetails.map((ad: any) => setArtifactBelongsTo(ad, `Component: ${componentName} (SCE)`, releaseVersion, release.sourceCodeEntry)))
            }
            
            if (release.variantDetails && release.variantDetails.length) {
                release.variantDetails.forEach((vd: any) => {
                    if (vd.outboundDeliverableDetails && vd.outboundDeliverableDetails.length) {
                        vd.outboundDeliverableDetails.forEach((odd: any) => {
                            if (odd.artifactDetails && odd.artifactDetails.length) {
                                artifacts.push.apply(artifacts, odd.artifactDetails.map((ad: any) => setArtifactBelongsTo(ad, `Component: ${componentName} (Deliverable)`, `${releaseVersion} - ${odd.displayIdentifier}`, odd.uuid)))
                            }
                        })
                    }
                })
            }
            // Decided by the child release's own component, not the product's.
            for (const ad of artifacts) ad.fileNotScanned = ownFileNotScanned(ad, release.componentDetails)
            
            return artifacts
        }
        
        underlyingParentReleases.value.forEach((pr: any) => {
            if (pr.releaseDetails) {
                const componentName = pr.releaseDetails.componentDetails ? pr.releaseDetails.componentDetails.name : 'Unknown'
                const releaseVersion = pr.releaseDetails.version || 'Unknown Version'
                underlyingArtifacts.push.apply(underlyingArtifacts, collectArtifactsFromRelease(pr.releaseDetails, componentName, releaseVersion))
                
                if (pr.releaseDetails.parentReleases && pr.releaseDetails.parentReleases.length) {
                    pr.releaseDetails.parentReleases.forEach((nestedPr: any) => {
                        if (nestedPr.releaseDetails) {
                            const nestedComponentName = nestedPr.releaseDetails.componentDetails ? nestedPr.releaseDetails.componentDetails.name : 'Unknown'
                            const nestedReleaseVersion = nestedPr.releaseDetails.version || 'Unknown Version'
                            underlyingArtifacts.push.apply(underlyingArtifacts, collectArtifactsFromRelease(nestedPr.releaseDetails, nestedComponentName, nestedReleaseVersion))
                        }
                    })
                }
            }
        })
    }
    
    return underlyingArtifacts
})

const hasKnownDependencyTrackIntegration: ComputedRef<boolean> = computed((): boolean => {
    return artifacts.value.some((artifact: any) => artifact.metrics && artifact.metrics.dependencyTrackFullUri)
})

const dtrackProjectUuids: ComputedRef<string[]> = computed((): string[] => {
    const projectUuids: string[] = []
    artifacts.value.forEach((artifact: any) => {
        if (artifact.metrics && artifact.metrics.dependencyTrackFullUri) {
            const parts = artifact.metrics.dependencyTrackFullUri.split('/projects/')
            if (parts.length > 1) {
                const projectUuid = parts[parts.length - 1]
                if (projectUuid && !projectUuids.includes(projectUuid)) {
                    projectUuids.push(projectUuid)
                }
            }
        }
    })
    return projectUuids
})

const outboundDeliverables: ComputedRef<any> = computed((): any => {
    let outboundDeliverables: any[] = []
    if(updatedRelease.value && updatedRelease.value.variantDetails && updatedRelease.value.variantDetails.length){
        updatedRelease.value.variantDetails.forEach ((vd: any) => {
            if (vd.outboundDeliverableDetails && vd.outboundDeliverableDetails.length) {
                outboundDeliverables.push.apply(outboundDeliverables, vd.outboundDeliverableDetails)
            }
        })
    }
    return outboundDeliverables
})

const inboundDeliverables: ComputedRef<any> = computed((): any => {
    let inboundDeliverables: any[] = []

    if(updatedRelease.value && updatedRelease.value.inboundDeliverableDetails && updatedRelease.value.inboundDeliverableDetails.length){
        inboundDeliverables = updatedRelease.value.inboundDeliverableDetails
    }
    return inboundDeliverables
})

const commits: ComputedRef<any> = computed((): any => {
    let commits: any[] = []

    if (updatedRelease.value && updatedRelease.value.commitsDetails && updatedRelease.value.commitsDetails.length) {
        commits = updatedRelease.value.commitsDetails
    } else if (updatedRelease.value && updatedRelease.value.sourceCodeEntryDetails && updatedRelease.value.sourceCodeEntryDetails.commit) {
        commits = [updatedRelease.value.sourceCodeEntryDetails]
    }
    return commits
})

const pullRequests: ComputedRef<any[]> = computed((): any[] => {
    return (updatedRelease.value && updatedRelease.value.pullRequests) ? updatedRelease.value.pullRequests : []
})

const failedReleaseCommitsFlattened: ComputedRef<any[]> = computed((): any[] => {
    const flattened: any[] = []
    const mainCommitHashes = new Set(commits.value.map((c: any) => c.commit))
    if (updatedRelease.value && updatedRelease.value.intermediateFailedReleases) {
        for (const failedRelease of updatedRelease.value.intermediateFailedReleases) {
            if (failedRelease.commits && failedRelease.commits.length) {
                for (const commit of failedRelease.commits) {
                    if (!mainCommitHashes.has(commit.commit)) {
                        flattened.push({
                            ...commit,
                            releaseVersion: failedRelease.releaseVersion,
                            releaseLifecycle: failedRelease.releaseLifecycle,
                            releaseUuid: failedRelease.releaseUuid
                        })
                    }
                }
            }
        }
    }
    return flattened
})

const showUploadArtifactModal: Ref<boolean> = ref(false)
const artifactUploadData = ref({
    file: null,
    tag: '',
    uuid: '',
    artifactType: ''
})
const fileList: Ref<any> = ref([])
const artifactType: Ref<any> = ref(null)
const fileTag = ref('')
function onFileChange(newFileList: any) {
    fileList.value = newFileList
}
const submitForm = async () => {
    artifactUploadData.value.file = fileList.value?.file.file
    artifactUploadData.value.uuid = updatedRelease.value.uuid
    artifactUploadData.value.tag = fileTag.value
    artifactUploadData.value.artifactType = artifactType.value
    const formData = new FormData()
    for (const key of Object.keys(artifactUploadData.value)) {
        if (artifactUploadData.value[key] !== undefined && artifactUploadData.value[key] !== null) {
            formData.append(key, artifactUploadData.value[key])
        }
    }
    const uploadResp = await fetchWithAuth('/api/manual/v1/artifact/upload', {
        method: 'POST',
        body: formData
    })
    if (uploadResp.ok) {
        showUploadArtifactModal.value = false
        await fetchRelease()
    } else {
        notify('error', 'Upload Failed', `HTTP ${uploadResp.status}: ${uploadResp.statusText}`)
    }
    
};
const downloadArtifact = async (art: any, raw: boolean, version?: string) => {
    try {
        // The one download URL builder (TEA-30, design 3.5.2): a version that is not an integer
        // throws here and shows through the catch below, rather than fetching the latest version.
        const url = artifactDownloadUrl(art.uuid, raw, version)
        const downloadResp = await downloadArtifactBytes(url)
        // The file name is made in one place, shared with the release map (artifactFileName).
        const artType = artifactMediaType(art)
        const fileName = artifactFileName(art, raw, version)
        
        saveBlob(downloadResp, fileName, artType)
    } catch (err) {
        notify('error', 'Error', 'Error on artifact download' + err)
        console.error(err)
    }

}

const findReleasesSharedByArtifact = async(id: string) => {
    const response = await graphqlClient.query({
        query: gql`
            query FetchArtifactReleases($artUuid: ID!) {
                artifactReleases(artUuid: $artUuid) {
                    uuid
                    version
                    createdDate
                    sourceCodeEntryDetails {
                        uuid
                        commit
                    }
                }
            }`,
        variables: { artUuid: id }
    })
    return response.data.artifactReleases
}
const getBomVersion = async(id: string) => {
    const response = await graphqlClient.query({
        query: gql`
            query FetchArtifactBomSerial($artUuid: ID!) {
                artifactBomLatestVersion(artUuid: $artUuid)
            }`,
        variables: { artUuid: id }
    })
    return response.data.artifactBomLatestVersion
}
async function deleteArtifactFromRelease(artifactUuid: string) {
    const swalResult = await Swal.fire({
        title: 'Delete Artifact',
        text: 'Are you sure you want to remove this artifact from the release?',
        icon: 'warning',
        showCancelButton: true,
        confirmButtonColor: '#d33',
        cancelButtonColor: '#3085d6',
        confirmButtonText: 'Yes, delete it!'
    })

    if (swalResult.isConfirmed) {
        try {
            updatedRelease.value.artifacts = updatedRelease.value.artifacts.filter(
                (artifact: any) => artifact !== artifactUuid
            )
            await save()
            notify('success', 'Success', 'Artifact removed from release')
        } catch (error: any) {
            console.error('Error deleting artifact from release:', error)
            notify('error', 'Error', 'Failed to remove artifact from release')
        }
    } else if (swalResult.dismiss === Swal.DismissReason.cancel) {
        notify('info', 'Cancelled', 'Artifact removal cancelled.')
    }
}

async function uploadNewBomVersion (art: any) {
    
    const isBomArtifact = commonFunctions.isCycloneDXBomArtifact(art)
    let questionText = ''
    if (hasLostStoredBom(art, isBomArtifact)) {
        // No serial number or version to show or query; uploading a file is how it is repaired.
        questionText = `This Artifact has no stored BOM (no serial number is recorded), so it cannot be downloaded. \nUploading a file will restore it as this Artifact's BOM.`
    } else if (isBomArtifact && art.internalBom) {
        const releasesSharingThisArtifact = await findReleasesSharedByArtifact(art.uuid)
   
        const latestBomVersion: string = await getBomVersion(art.uuid)
        
        if(releasesSharingThisArtifact && releasesSharingThisArtifact.length > 1){
            const releaseVersions = releasesSharingThisArtifact.map(function(r: any){
                return r.version;
            }).join(", ");
            questionText = `This Artifact has serial number \`${art.internalBom.id}\` and version \`${latestBomVersion}\` is currently shared with the following releases - <${releaseVersions}> - if you upload a new Artifact version with the same serial number and incremented version, it will be updated for all these releases. If instead you upload a new Artifact version with a new serial number, this release will be switched to the Artifact you are uploading, while all other mentioned releases will be unaffected. `
        }else {
            questionText = `This Artifact has serial number: \`${art.internalBom.id}\`. \nIf you upload a new Artifact version with the same serial number, it will be recorded as a new version of the same Artifact (recommended).\nIf instead you upload a new Artifact version with a new serial number, the Artifact reference will be switched to the Artifact you are uploading.`
        }


    }else {
        const fileDigestRecord = art.digestRecords?.find((dr: any) => dr.scope === 'ORIGINAL_FILE')
        if (fileDigestRecord?.digest) {
            questionText = `This Artifact has a file with digest \`${fileDigestRecord.digest}\` and version \`${art.version}\`. \nIf you upload a new file, the artifact reference will be switched to the file you are uploading.`
        } else {
            questionText = `This is an externally stored Artifact \`${art.displayIdentifier || art.uuid}\`. \nIf you upload a new file, the artifact will be replaced with the file you are uploading.`
        }
    }


    const swalResult = await Swal.fire({
        title: 'Update Artifact',
        text: questionText,
        showCancelButton: true,
        confirmButtonText: 'Confirm',
        cancelButtonText: 'Cancel'
    })

    if (swalResult.isConfirmed) {
        showAddNewBomVersionModal.value = true
        artifactToUpdate.value = art
        // A lost BOM no longer carries belongsTo in its internalBom; take it from the row, so the
        // repair upload gets the deliverable's or source code entry's context, not the release's.
        addNewBomBelongsTo.value = art?.internalBom?.belongsTo
            ?? (hasLostStoredBom(art, isBomArtifact) ? artifactBelongsToForRow(art.belongsTo) : undefined)
        deliverableAddArtifactSceId.value = art.belongsToUUID
    }else{
        Swal.fire({ titleText: 'Cancelled', text: 'Cancelled Artifact Update', icon: 'error' })
    }
    
}

/**
 * The Device Support Statement (FDA labeling VI.A), for a patient, caregiver or biomed reader.
 *
 * Same collector as the addendum, so the two documents cannot disagree about the device's
 * dates -- but a different reader, so it carries no inventory, no purls and no counts.
 *
 * BLOCKED rather than degraded when it cannot be generated honestly. A component release is
 * not a device; an unauthored prose slot would leave an empty section, and on a patient-facing
 * document a silent gap is itself the misleading thing. The block names what is missing and
 * where to fix it.
 */
async function exportDeviceSupportStatement () {
    try {
        bomExportPending.value = true
        const orgUuid = updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid
        if (!orgUuid) {
            Swal.fire({ titleText: 'Statement not generated', text: 'This release did not carry an organization, so the required text cannot be'
                + ' resolved. Reload the page and try again.', icon: 'error' })
            return
        }
        // Collect, refuse, render, download -- all four in the shared helper, which the
        // shipment entry point on the Distribution page calls too (plan 7h). A FAILED
        // outcome is "something went wrong"; a BLOCKED one is "this document must not exist
        // yet", and the two have always been shown differently here.
        const outcome = await generateDeviceSupportStatement(graphqlClient as any, {
            releaseUuid: updatedRelease.value.uuid, orgUuid
        })
        if (!outcome.ok) {
            Swal.fire({ titleText: 'Statement not generated', text: outcome.message, icon: outcome.kind === 'BLOCKED' ? 'warning' : 'error' })
            return
        }
        notify('success', 'Statement exported', 'Device support statement downloaded.')
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.extractGraphQLErrorMessage(err), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

/**
 * The FDA support addendum (FDA-Readiness-1 7g): a DIFFERENT DOCUMENT that shares the
 * export modal.
 *
 * Assembled client-side by collectAddendumData, which is deliberately document-agnostic --
 * the PDF and the Device Support Statement consume the same collector unchanged. A
 * server-rendered CSV would have been a second source of truth for the same document.
 *
 * REFUSES rather than downloading a partial. A truncated addendum is the dangerous output:
 * a regulatory document that looks complete while under-reporting how many components have
 * no support attestation, which is the one number a reviewer is looking for. The collector
 * returns no data at all on any refusal, so there is nothing here to accidentally save.
 */
async function exportFdaAddendum (mediaType: string) {
    try {
        bomExportPending.value = true
        const orgUuid = updatedRelease.value.org || updatedRelease.value.orgDetails?.uuid
        if (!orgUuid) {
            // Refused in the same voice as every other refusal. Without this the operator
            // gets a raw GraphQL variable-coercion message about $orgUuid, which reads as a
            // server fault rather than as "this release did not carry its org".
            Swal.fire({ titleText: 'Addendum not generated', text: 'This release did not carry an organization, so the labeling statements'
                + ' cannot be resolved. Reload the page and try again.', icon: 'error' })
            return
        }
        const result = await collectAddendumData(
            graphqlClient as any, updatedRelease.value.uuid, orgUuid)
        if (!result.ok) {
            Swal.fire({ titleText: 'Addendum not generated', text: result.error, icon: 'error' })
            return
        }
        // The collection is identical for both encodings -- only the rendering differs -- so
        // the branch is here rather than at the top. That keeps ONE refusal path: a partial
        // document must be impossible in both formats, not in whichever one was written first.
        const asPdf = mediaType === 'FDA_ADDENDUM_PDF'
        // Refused BEFORE rendering, in the same voice as every other addendum refusal.
        // pdfmake ships Roboto only and silently DROPS a character it cannot draw, so a
        // component named in Japanese would leave a blank cell in a document meant to be
        // complete -- while the CSV for the same release shows the text.
        const unrenderable = asPdf ? findUnrenderableText(result.data) : null
        if (unrenderable) {
            Swal.fire({ titleText: 'Addendum not generated', text: unrenderable, icon: 'error' })
            return
        }
        const blob = asPdf
            ? await renderAddendumPdfBlob(result.data)
            : new Blob([renderAddendumCsv(result.data)], { type: 'text/csv;charset=utf-8' })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        link.download = asPdf ? addendumPdfFileName(result.data) : addendumFileName(result.data)
        // append -> click -> remove -> revoke, following utils/bovExport.ts rather than the
        // older exports in this file: revoking the URL of a DETACHED anchor races the
        // browser's own fetch of it in some engines, and a silently empty download is a
        // particularly bad failure for a document someone is about to file.
        document.body.appendChild(link)
        link.click()
        document.body.removeChild(link)
        window.URL.revokeObjectURL(link.href)
        notify('success', 'Addendum exported',
            `${asPdf ? 'PDF' : 'CSV'}: ${result.data.totalComponents} components,`
            + ` ${result.data.unassessedComponents} with no attestation.`)
    } catch (err: any) {
        // extractGraphQLErrorMessage, not the parseGraphQLError(err.message) its neighbours
        // use: this catch only fires on throws collectAddendumData did NOT convert into a
        // refusal, so err may be anything -- and parseGraphQLError calls startsWith on its
        // argument, throwing a TypeError out of the catch itself when there is no string
        // message. That exact defect was found on the previous PR in this feature.
        Swal.fire({ titleText: 'Error!', text: commonFunctions.extractGraphQLErrorMessage(err), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

/**
 * The Support documents' own export entry point.
 *
 * NOT exportReleaseSbom. Routing the support documents through that signature meant handing it
 * tldOnly, ignoreDev, the structure and the rebom type -- four BOM-shaping arguments none of
 * these documents reads -- and a reviewer had to follow the call two frames deep to learn they
 * were discarded. That is the same "enabled and silently ignored" shape the controls
 * themselves were hidden to avoid, moved into the call site.
 *
 * The media type still does the routing, because it is what the radio group writes.
 */
async function exportSupportDocument () {
    if (selectedSbomMediaType.value === 'DEVICE_STATEMENT') return exportDeviceSupportStatement()
    return exportFdaAddendum(selectedSbomMediaType.value)
}

/**
 * SBOM readiness score of the export (SCORE-6). The content options are the export's own, mapped
 * by buildReleaseScoreVariables exactly as exportReleaseSbom maps them; the two metadata switches
 * are not sent, so the score follows the organization setting (SCORE-12 ADR-3). Each click
 * mounts a fresh SbomScorePanel (sbomScoreRun is its key), which runs the query, owns the 185 s
 * abort and shows the report or the error in this dialog.
 * The snapshot, the options-changed line and the disabled state live in useReleaseSbomScore.
 */
const releaseSbomScoreDisabled: ComputedRef<boolean> = computed((): boolean =>
    exportBomType.value !== 'SBOM' || selectedSbomMediaType.value !== 'JSON')

function currentReleaseScoreVariables (): Record<string, any> {
    return buildReleaseScoreVariables({
        release: updatedRelease.value.uuid,
        tldOnly: tldOnly.value,
        ignoreDev: ignoreDev.value,
        selectedBomStructureType: selectedBomStructureType.value,
        selectedRebomType: selectedRebomType.value,
        computedExcludeCoverageTypes: computedExcludeCoverageTypes.value,
        exportMetadataArgsUnsupported: exportMetadataArgsUnsupported.value,
        excludeFileComponents: excludeFileComponentsRequested.value,
        includeDevClassified: includeDevClassifiedRequested.value
    })
}

const releaseSbomScore = useReleaseSbomScore({
    variables: currentReleaseScoreVariables,
    formDisabled: () => releaseSbomScoreDisabled.value,
    sbomForm: () => exportBomType.value === 'SBOM'
})
const sbomScoreRequested = releaseSbomScore.requested
const releaseSbomScoreShown = releaseSbomScore.shown
const sbomScorePending = releaseSbomScore.pending
const sbomScoreRun = releaseSbomScore.run
const releaseSbomScoreOptionsChanged = releaseSbomScore.optionsChanged
const releaseSbomScoreButtonDisabled = releaseSbomScore.buttonDisabled
const scoreReleaseSbom = releaseSbomScore.score

// SCORE-35: whether the last exported file is signed, read from the file itself (design 3.5).
// Null until this dialog exports: before an export the dialog says nothing about signing.
const lastExportSigning: Ref<SignedStatus | null> = ref(null)
const lastExportMediaType: Ref<ExportMediaType> = ref('JSON')
const exportSigningLine: ComputedRef<string | null> = computed((): string | null =>
    lastExportSigning.value ? signingLineFor(lastExportSigning.value, lastExportMediaType.value) : null)

async function loadReleaseSbomScore (signal: AbortSignal): Promise<string> {
    const variables = releaseSbomScore.scoredVariables()
    const resp: any = await graphqlClient.query({
        // FDAW-280: the Dev switch has its own query, so the switch-off form scores on any server.
        query: releaseScoreUsesDevSwitch(variables) ? graphqlQueries.ReleaseSbomScoreWithDevGql : graphqlQueries.ReleaseSbomScoreGql,
        variables,
        fetchPolicy: 'no-cache',
        context: { fetchOptions: { signal } }
    })
    return resp.data?.releaseSbomScore
}

/**
 * The score of one BOM artifact (SCORE-6), offered beside its Download icon: the augmented
 * document, latest version (design D-11). The dialog scores on open and drops the report on close.
 */
const showSbomScoreModal: Ref<boolean> = ref(false)
const sbomScoreArtifact: Ref<any> = ref(null)
const sbomArtifactScorePending: Ref<boolean> = ref(false)
const sbomScoreArtifactRun: Ref<number> = ref(0)

function openSbomScoreModal (artifact: any) {
    if (sbomArtifactScorePending.value) return
    sbomScoreArtifact.value = artifact
    sbomScoreArtifactRun.value++
    showSbomScoreModal.value = true
}

async function loadArtifactSbomScore (signal: AbortSignal): Promise<string> {
    const resp: any = await graphqlClient.query({
        query: graphqlQueries.ArtifactSbomScoreGql,
        variables: { artifact: sbomScoreArtifact.value.uuid, raw: false, profiles: [...SBOM_SCORE_PROFILES] },
        fetchPolicy: 'no-cache',
        context: { fetchOptions: { signal } }
    })
    return resp.data?.artifactSbomScore
}

/** The scan status of one BOM artifact (TPF-115 child 2): why it is or is not scanned. Loads on open and on Refresh. */
const showScanStatusModal: Ref<boolean> = ref(false)
const scanStatusArtifact: Ref<any> = ref(null)
const scanStatusRun: Ref<number> = ref(0)
// Bumped when the Safety Context sub-tab changes a proposal, so the pending badge on the BOM Components tab reloads.
const safetyRefreshKey: Ref<number> = ref(0)

function openScanStatusModal (artifact: any) {
    scanStatusArtifact.value = artifact
    scanStatusRun.value++
    showScanStatusModal.value = true
}

function loadScanStatusOf (artifactUuid: string) {
    return loadArtifactScanStatus(graphqlClient, artifactUuid)
}

/** The scan status panel's Re-apply findings: requeue the BOM's fan-out (the server checks write). */
function requeueScanFanOutOf (artifactUuid: string) {
    return requeueArtifactScanFanOut(graphqlClient, artifactUuid)
}

function runSbomExport (mutation: any, variables: Record<string, any>): Promise<any> {
    return graphqlClient.mutate({ mutation, variables, fetchPolicy: 'no-cache' })
}

async function exportReleaseSbom (tldOnly: boolean, ignoreDev: boolean, selectedBomStructureType: string, selectedRebomType: string, mediaType: string) {
    // The two support-document redirects that used to open this function are GONE, not
    // merely unused: the Support documents are their own bom type with their own form and
    // their own handler (exportSupportDocument), so nothing can reach here asking for one.
    // Keeping unreachable redirects would leave two entry points for one document and invite
    // the next reader to add a third.
    // The signing line describes the file of this export, so the last one's goes first.
    lastExportSigning.value = null
    try {
        bomExportPending.value = true
        const excludeCoverageTypes = computedExcludeCoverageTypes.value.length > 0 ? computedExcludeCoverageTypes.value : null
        const baseVariables: Record<string, any> = {
            release: updatedRelease.value.uuid,
            tldOnly: tldOnly,
            ignoreDev: ignoreDev,
            structure: selectedBomStructureType,
            belongsTo: selectedRebomType ? selectedRebomType : null,
            mediaType: mediaType.toUpperCase(),
            excludeCoverageTypes: excludeCoverageTypes
        }
        // The retry rule lives in utils/exportMetadataFallback so it can be RUN -- including
        // the case that matters most, that the server's deliberate refusal is NOT retried
        // into the flagless document the refusal exists to prevent.
        const fullVariables: Record<string, any> = {
            ...baseVariables,
            // Three outcomes, and the no-switch one must be NULL rather than false --
            // the rule and the reason live in utils/exportMetadataFallback so they can
            // be run, because nothing in the unit suite mounts this component.
            includeSupportMetadata: supportMetadataArg(
                orgSupportInjectionEnabled.value, includeSupportMetadata.value),
            includeInternalMetadata: includeInternalMetadata.value
        }
        // Which document goes with the file switch on or off, and that a switched export is
        // never retried without it, are in utils/useFileComponentsSwitch.
        const attempt = await fileComponentsSwitch.exportReleaseSbom({
            run: runSbomExport,
            baseVariables,
            fullVariables,
            isDriftError: isSchemaDriftError,
            includeDevClassified: includeDevClassifiedRequested.value
        })
        if (attempt.justDiscovered) {
            // Latched only now that the flagless document has actually WORKED, and said out
            // loud exactly once. Every later export is flagless too -- the form says so from
            // here on, because repeating this toast per export is noise and leaving the
            // switches looking live is the lie-by-omission the feature exists to remove.
            exportMetadataArgsUnsupported.value = true
            notify('warning', 'Metadata options ignored',
                'This server does not support the per-export metadata options yet, so the'
                + ' export used the organization default.')
        }
        const gqlResp: any = attempt.data
        let blobType = mediaType === 'JSON' ? 'application/json' : mediaType === 'EXCEL' ? 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' : 'text/csv'
        let exportContent = gqlResp.data.releaseSbomExport
        // SCORE-35: the status line reads the document received, before any re-serialisation.
        // CSV and EXCEL carry no stamp; the line says signing applies to JSON only.
        lastExportMediaType.value = mediaType as ExportMediaType
        lastExportSigning.value = mediaType === 'JSON' ? signatureStatus(exportContent) : { kind: 'UNSTAMPED' }
        if (mediaType === 'JSON') {
            if (typeof exportContent !== 'string') {
                exportContent = JSON.stringify(exportContent, null, 2)
            }
        } else if (mediaType === 'EXCEL') {
            const binary = atob(exportContent);
            exportContent = Uint8Array.from(binary, c => c.charCodeAt(0));
        }
        const blob = new Blob([exportContent], { type: blobType })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        let downloadExtension = "cdx.json"
        if (mediaType === 'EXCEL'){
            downloadExtension = "xlsx"
        } else if (mediaType === 'CSV') {
            downloadExtension = "csv"
        }
        link.download = updatedRelease.value.uuid + '-release-bom.' + downloadExtension
        link.click()
        notify('info', 'Processing Download', 'Your artifact is being downloaded...')
    } catch (err: any) {
        if (devClassifiedSwitch.latchRefusal(err)) {
            // This server cannot include the Dev components; nothing was exported. Say why.
            Swal.fire({ titleText: 'Error!', text: err.message, icon: 'error' })
            return
        }
        if (fileComponentsSwitch.latchRefusal(err)) {
            // This server cannot leave the files out; nothing was exported. Say why.
            Swal.fire({ titleText: 'Error!', text: err.message, icon: 'error' })
            return
        }
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

async function triggerReleaseCompletionFinalizer() {
    try {
        refreshPending.value = true
        const gqlResp: any = await graphqlClient.mutate({
            mutation: gql`
                mutation triggerReleasecompletionfinalizer($release: ID!) {
                    triggerReleasecompletionfinalizer(release: $release)
                }
            `,
            variables: {
                release: releaseUuid.value
            },
            fetchPolicy: 'no-cache'
        })
        
        if (gqlResp.data.triggerReleasecompletionfinalizer) {
            notify('success', 'Refresh Triggered', 'Changes refresh has been triggered successfully')
            // Optionally refresh the release data
            await fetchRelease()
        }
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        refreshPending.value = false
    }
}

async function exportReleaseObom () {
    try {
        bomExportPending.value = true
        const gqlResp: any = await graphqlClient.query({
            query: gql`
                query exportAsObomManual($releaseUuid: ID!) {
                    exportAsObomManual(releaseUuid: $releaseUuid)
                }
            `,
            variables: {
                releaseUuid: updatedRelease.value.uuid
            },
            fetchPolicy: 'no-cache'
        })
        const fileName = updatedRelease.value.uuid + '-obom.json'
        const blob = new Blob([gqlResp.data.exportAsObomManual], { type: 'application/json' })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        link.download = fileName
        link.click()
        notify('info', 'Processing Download', 'Your artifact is being downloaded...')
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

async function exportReleaseCle () {
    try {
        bomExportPending.value = true
        const gqlResp: any = await graphqlClient.query({
            query: gql`
                query exportReleaseCleManual($releaseUuid: ID!) {
                    exportReleaseCleManual(releaseUuid: $releaseUuid)
                }
            `,
            variables: {
                releaseUuid: updatedRelease.value.uuid
            },
            fetchPolicy: 'no-cache'
        })
        const json = gqlResp.data?.exportReleaseCleManual
        if (!json) {
            notify('warning', 'Empty CLE', 'No lifecycle events recorded for this release yet.')
            return
        }
        const versionLabel = (updatedRelease.value.version || updatedRelease.value.uuid).toString().replace(/[^a-zA-Z0-9\-._]/g, '_')
        const fileName = `${versionLabel}.cle.json`
        const blob = new Blob([json], { type: 'application/json' })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        link.download = fileName
        link.click()
        notify('info', 'Processing Download', 'Your CLE document is being downloaded...')
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

function getSnapshotSuffix(): string {
    if (vdrSnapshotType.value === 'APPROVAL' && vdrTargetApproval.value) {
        // Look up approval entry name for filename
        const approvalEvent = updatedRelease.value?.approvalEvents?.find((e: any) => e.approvalEntry === vdrTargetApproval.value)
        const approvalName = approvalEvent?.approvalEntryName || 'approval'
        const normalizedApprovalName = approvalName.toLowerCase().replace(/[^a-zA-Z0-9\-._]/g, '_')
        return `-snapshot-${normalizedApprovalName}`
    }
    if (vdrSnapshotType.value === 'FIRST_SCANNED') {
        return '-snapshot-first-scanned'
    }
    if (vdrSnapshotType.value === 'LIFECYCLE' && vdrTargetLifecycle.value) {
        return `-snapshot-${vdrTargetLifecycle.value.toLowerCase()}`
    }
    if (vdrSnapshotType.value === 'DATE' && vdrCutoffDate.value) {
        return '-snapshot-date'
    }
    return ''
}

async function exportReleaseVex () {
    // Routed through releaseCdxVexExport* / releaseOpenVexExport* depending on vexFormat,
    // threading includeInTriage. Shares snapshot-state refs (vdrSnapshotType / vdrCutoffDate /
    // vdrTargetLifecycle / vdrTargetApproval) with the VDR form by design — only one export
    // flow is open at a time. includeSuppressed is hardcoded true for VEX: consumers need
    // non-actionable decisions (NOT_AFFECTED / FALSE_POSITIVE / RESOLVED) in the document.
    try {
        bomExportPending.value = true

        if (vdrSnapshotType.value === 'DATE' && !vdrCutoffDate.value) {
            notify('warning', 'Validation Error', 'Please select a cut-off date')
            return
        }
        if (vdrSnapshotType.value === 'LIFECYCLE' && !vdrTargetLifecycle.value) {
            notify('warning', 'Validation Error', 'Please select a lifecycle stage')
            return
        }
        if (vdrSnapshotType.value === 'APPROVAL' && !vdrTargetApproval.value) {
            notify('warning', 'Validation Error', 'Please select an approval entry')
            return
        }
        if (vdrSnapshotType.value === 'FIRST_SCANNED' && !vdrFirstScannedDate.value) {
            notify('warning', 'Validation Error', 'First scanned date unavailable for this release')
            return
        }

        const upToDateIso = vdrSnapshotType.value === 'FIRST_SCANNED'
            ? vdrFirstScannedDate.value
            : (vdrSnapshotType.value === 'DATE' && vdrCutoffDate.value
                ? new Date(vdrCutoffDate.value).toISOString()
                : null)
        const targetLifecycle = vdrSnapshotType.value === 'LIFECYCLE' ? vdrTargetLifecycle.value : null
        const targetApproval = vdrSnapshotType.value === 'APPROVAL' ? vdrTargetApproval.value : null

        // Mutation name is computed from {format, approval-snapshot?}. Approval variants are
        // SaaS-only and carry an extra targetApproval variable.
        const isOpenVex = vexFormat.value === 'OPENVEX'
        const isApproval = vdrSnapshotType.value === 'APPROVAL'
        const mutationName = (isOpenVex ? 'releaseOpenVexExport' : 'releaseCdxVexExport')
            + (isApproval ? 'WithApproval' : '')

        const approvalArgsSig = isApproval
            ? ', $targetApproval: String'
            : ''
        const approvalFieldArgs = isApproval
            ? ', targetApproval: $targetApproval'
            : ''

        const mutationDoc = gql`
            mutation ${mutationName}($release: ID!, $includeSuppressed: Boolean, $includeInTriage: Boolean, $upToDate: DateTime, $targetLifecycle: ReleaseLifecycleEnum${approvalArgsSig}) {
                ${mutationName}(release: $release, includeSuppressed: $includeSuppressed, includeInTriage: $includeInTriage, upToDate: $upToDate, targetLifecycle: $targetLifecycle${approvalFieldArgs})
            }
        `

        const variables: any = {
            release: updatedRelease.value.uuid,
            includeSuppressed: true,
            includeInTriage: vexIncludeInTriage.value,
            upToDate: upToDateIso,
            targetLifecycle: targetLifecycle
        }
        if (isApproval) {
            variables.targetApproval = targetApproval
        }

        const gqlResp: any = await graphqlClient.mutate({
            mutation: mutationDoc,
            variables,
            fetchPolicy: 'no-cache'
        })
        let exportContent: string = gqlResp.data[mutationName]

        if (typeof exportContent !== 'string') {
            exportContent = JSON.stringify(exportContent, null, 2)
        }
        const snapshotSuffix = getSnapshotSuffix()
        const formatSuffix = isOpenVex ? '.openvex.json' : '.cdx.json'
        const fileName = updatedRelease.value.uuid + '-vex' + snapshotSuffix + formatSuffix
        const blob = new Blob([exportContent], { type: 'application/json' })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        link.download = fileName
        link.click()
        window.URL.revokeObjectURL(link.href)
        notify('info', 'Processing Download', 'Your VEX is being downloaded...')
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

async function exportReleaseVdr () {
    try {
        bomExportPending.value = true
        
        // Validate required fields based on snapshot type
        if (vdrSnapshotType.value === 'DATE' && !vdrCutoffDate.value) {
            notify('warning', 'Validation Error', 'Please select a cut-off date')
            return
        }
        if (vdrSnapshotType.value === 'LIFECYCLE' && !vdrTargetLifecycle.value) {
            notify('warning', 'Validation Error', 'Please select a lifecycle stage')
            return
        }
        if (vdrSnapshotType.value === 'APPROVAL' && !vdrTargetApproval.value) {
            notify('warning', 'Validation Error', 'Please select an approval entry')
            return
        }
        if (vdrSnapshotType.value === 'FIRST_SCANNED' && !vdrFirstScannedDate.value) {
            notify('warning', 'Validation Error', 'First scanned date unavailable for this release')
            return
        }
        
        // Only send the relevant parameter based on snapshot type
        const upToDateIso = vdrSnapshotType.value === 'FIRST_SCANNED'
            ? vdrFirstScannedDate.value
            : (vdrSnapshotType.value === 'DATE' && vdrCutoffDate.value 
                ? new Date(vdrCutoffDate.value).toISOString() 
                : null)
        const targetLifecycle = vdrSnapshotType.value === 'LIFECYCLE' ? vdrTargetLifecycle.value : null
        const targetApproval = vdrSnapshotType.value === 'APPROVAL' ? vdrTargetApproval.value : null
        
        // Use different mutations based on snapshot type
        let gqlResp: any
        let exportContent: string
        
        if (vdrSnapshotType.value === 'APPROVAL') {
            // SaaS-only mutation for approval snapshots
            gqlResp = await graphqlClient.mutate({
                mutation: gql`
                    mutation releaseVdrExportWithApproval($release: ID!, $includeSuppressed: Boolean, $upToDate: DateTime, $targetLifecycle: ReleaseLifecycleEnum, $targetApproval: String) {
                        releaseVdrExportWithApproval(release: $release, includeSuppressed: $includeSuppressed, upToDate: $upToDate, targetLifecycle: $targetLifecycle, targetApproval: $targetApproval)
                    }
                `,
                variables: {
                    release: updatedRelease.value.uuid,
                    includeSuppressed: vdrIncludeSuppressed.value,
                    upToDate: upToDateIso,
                    targetLifecycle: targetLifecycle,
                    targetApproval: targetApproval
                },
                fetchPolicy: 'no-cache'
            })
            exportContent = gqlResp.data.releaseVdrExportWithApproval
        } else {
            // CE-compatible mutation for date/lifecycle snapshots
            gqlResp = await graphqlClient.mutate({
                mutation: gql`
                    mutation releaseVdrExport($release: ID!, $includeSuppressed: Boolean, $upToDate: DateTime, $targetLifecycle: ReleaseLifecycleEnum) {
                        releaseVdrExport(release: $release, includeSuppressed: $includeSuppressed, upToDate: $upToDate, targetLifecycle: $targetLifecycle)
                    }
                `,
                variables: {
                    release: updatedRelease.value.uuid,
                    includeSuppressed: vdrIncludeSuppressed.value,
                    upToDate: upToDateIso,
                    targetLifecycle: targetLifecycle
                },
                fetchPolicy: 'no-cache'
            })
            exportContent = gqlResp.data.releaseVdrExport
        }
        if (typeof exportContent !== 'string') {
            exportContent = JSON.stringify(exportContent, null, 2)
        }
        const snapshotSuffix = getSnapshotSuffix()
        const fileName = updatedRelease.value.uuid + '-vdr' + snapshotSuffix + '.cdx.json'
        const blob = new Blob([exportContent], { type: 'application/json' })
        const link = document.createElement('a')
        link.href = window.URL.createObjectURL(blob)
        link.download = fileName
        link.click()
        window.URL.revokeObjectURL(link.href)
        notify('info', 'Processing Download', 'Your VDR is being downloaded...')
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        bomExportPending.value = false
    }
}

async function exportReleaseVdrPdf() {
    try {
        vdrPdfExportPending.value = true
        
        // Validate required fields based on snapshot type
        if (vdrSnapshotType.value === 'DATE' && !vdrCutoffDate.value) {
            notify('warning', 'Validation Error', 'Please select a cut-off date')
            return
        }
        if (vdrSnapshotType.value === 'LIFECYCLE' && !vdrTargetLifecycle.value) {
            notify('warning', 'Validation Error', 'Please select a lifecycle stage')
            return
        }
        if (vdrSnapshotType.value === 'APPROVAL' && !vdrTargetApproval.value) {
            notify('warning', 'Validation Error', 'Please select an approval entry')
            return
        }
        if (vdrSnapshotType.value === 'FIRST_SCANNED' && !vdrFirstScannedDate.value) {
            notify('warning', 'Validation Error', 'First scanned date unavailable for this release')
            return
        }
        
        // Only send the relevant parameter based on snapshot type
        const upToDateIso = vdrSnapshotType.value === 'FIRST_SCANNED'
            ? vdrFirstScannedDate.value
            : (vdrSnapshotType.value === 'DATE' && vdrCutoffDate.value 
                ? new Date(vdrCutoffDate.value).toISOString() 
                : null)
        const targetLifecycle = vdrSnapshotType.value === 'LIFECYCLE' ? vdrTargetLifecycle.value : null
        const targetApproval = vdrSnapshotType.value === 'APPROVAL' ? vdrTargetApproval.value : null
        
        // Use different mutations based on snapshot type
        let gqlResp: any
        let vdrJson: any
        
        if (vdrSnapshotType.value === 'APPROVAL') {
            // SaaS-only mutation for approval snapshots
            gqlResp = await graphqlClient.mutate({
                mutation: gql`
                    mutation releaseVdrExportWithApproval($release: ID!, $includeSuppressed: Boolean, $upToDate: DateTime, $targetLifecycle: ReleaseLifecycleEnum, $targetApproval: String) {
                        releaseVdrExportWithApproval(release: $release, includeSuppressed: $includeSuppressed, upToDate: $upToDate, targetLifecycle: $targetLifecycle, targetApproval: $targetApproval)
                    }
                `,
                variables: {
                    release: updatedRelease.value.uuid,
                    includeSuppressed: vdrIncludeSuppressed.value,
                    upToDate: upToDateIso,
                    targetLifecycle: targetLifecycle,
                    targetApproval: targetApproval
                },
                fetchPolicy: 'no-cache'
            })
            vdrJson = gqlResp.data.releaseVdrExportWithApproval
        } else {
            // CE-compatible mutation for date/lifecycle snapshots
            gqlResp = await graphqlClient.mutate({
                mutation: gql`
                    mutation releaseVdrExport($release: ID!, $includeSuppressed: Boolean, $upToDate: DateTime, $targetLifecycle: ReleaseLifecycleEnum) {
                        releaseVdrExport(release: $release, includeSuppressed: $includeSuppressed, upToDate: $upToDate, targetLifecycle: $targetLifecycle)
                    }
                `,
                variables: {
                    release: updatedRelease.value.uuid,
                    includeSuppressed: vdrIncludeSuppressed.value,
                    upToDate: upToDateIso,
                    targetLifecycle: targetLifecycle
                },
                fetchPolicy: 'no-cache'
            })
            vdrJson = gqlResp.data.releaseVdrExport
        }
        if (typeof vdrJson === 'string') {
            try {
                vdrJson = JSON.parse(vdrJson)
            } catch (parseErr: any) {
                throw new Error('Failed to parse VDR response: ' + parseErr.message)
            }
        }
        
        const vulnerabilityData = (Array.isArray(vdrJson.vulnerabilities) ? vdrJson.vulnerabilities : []).map((v: any) => {
            let severity = v.ratings?.[0]?.severity?.toUpperCase() || 'UNASSIGNED'
            if (!['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'].includes(severity)) severity = 'UNASSIGNED'
            const purl = v.affects?.[0]?.ref || ''
            
            let analysisState = 'IN_TRIAGE'
            if (v.analysis?.state) {
                const stateMap: Record<string, string> = {
                    'not_affected': 'NOT_AFFECTED', 'false_positive': 'FALSE_POSITIVE', 'in_triage': 'IN_TRIAGE',
                    'exploitable': 'EXPLOITABLE', 'resolved': 'RESOLVED', 'resolved_with_pedigree': 'RESOLVED_WITH_PEDIGREE'
                }
                analysisState = stateMap[v.analysis.state] || 'IN_TRIAGE'
            }
            return { id: v.id || 'unknown', type: 'Vulnerability', severity, purl, analysisState }
        })
        
        // Build title for VDR
        const releaseName = updatedRelease.value.componentDetails?.name || updatedRelease.value.uuid
        const releaseVersion = updatedRelease.value.version || ''
        const title = `Vulnerability Disclosure Report (VDR) for release: ${releaseName}${releaseVersion ? `, version ${releaseVersion}` : ''}`
        
        // Build snapshot information for PDF
        let snapshotDate: string | undefined
        let snapshotType: string | undefined
        let cutoffDateForFilename: string | undefined
        
        // For current state (NONE), label the PDF with generation timestamp
        if (vdrSnapshotType.value === 'NONE') {
            snapshotType = 'Current State'
            snapshotDate = new Date().toLocaleString('en-CA', { hour12: false })
        }

        // Extract snapshot metadata from VDR properties (only for non-NONE snapshot types)
        const metadataProperties = vdrJson.metadata?.properties
        if (vdrSnapshotType.value !== 'NONE' && metadataProperties && Array.isArray(metadataProperties)) {
            const cutoffDateProp = metadataProperties.find((p: any) => p.name === 'VDR_CUTOFF_DATE')
            if (cutoffDateProp && cutoffDateProp.value) {
                // Parse ISO date string and format it
                snapshotDate = new Date(cutoffDateProp.value).toLocaleString('en-CA', { hour12: false })
                // Extract date portion for filename (YYYY-MM-DD)
                cutoffDateForFilename = new Date(cutoffDateProp.value).toISOString().slice(0, 10)
            }
            
            const snapshotTypeProp = metadataProperties.find((p: any) => p.name === 'VDR_SNAPSHOT_TYPE')
            const snapshotValueProp = metadataProperties.find((p: any) => p.name === 'VDR_SNAPSHOT_VALUE')
            
            if (snapshotTypeProp && snapshotValueProp) {
                if (snapshotTypeProp.value === 'LIFECYCLE') {
                    snapshotType = `By Lifecycle (${snapshotValueProp.value})`
                } else if (snapshotTypeProp.value === 'APPROVAL') {
                    snapshotType = `By Approval (${snapshotValueProp.value})`
                }
            } else if (vdrSnapshotType.value === 'FIRST_SCANNED') {
                snapshotType = 'First Scanned'
            } else if (vdrSnapshotType.value === 'DATE') {
                snapshotType = 'By Date'
            }
        }
        
        // Build filename: vdr-{normalized component name}-{normalized version}-{date}.pdf
        // Use actual cutoff date from VDR metadata if available, otherwise use today's date
        const normalizeForFilename = (str: string) => str.toLowerCase().replace(/[^a-zA-Z0-9\-._]/g, '_')
        const normalizedName = normalizeForFilename(releaseName)
        const normalizedVersion = normalizeForFilename(releaseVersion)
        const dateStr = cutoffDateForFilename || new Date().toISOString().slice(0, 10)
        const snapshotSuffix = getSnapshotSuffix()
        const filenamePrefix = `vdr-${normalizedName}${normalizedVersion ? `-${normalizedVersion}` : ''}${snapshotSuffix}-${dateStr}`
        
        const result = exportFindingsToPdf({
            data: vulnerabilityData,
            title,
            orgName: myorg.value?.name || 'Unknown',
            types: ['Vulnerability'],
            severities: ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW', 'UNASSIGNED'],
            includeAnalysis: true,
            includeSuppressed: vdrIncludeSuppressed.value,
            filenamePrefix,
            skipDateInFilename: true,
            hideTypeColumn: true,
            snapshotDate,
            snapshotType,
            includeToolAttribution: vdrIncludeToolAttribution.value
        })
        
        notify('info', 'Processing Download', 'Your VDR PDF is being downloaded...')
    } catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    } finally {
        vdrPdfExportPending.value = false
    }
}

//Compare
const releases: Ref<any[]> = ref([])
const gitdiff: Ref<string> = ref('')
const selectedReleaseId: Ref<string> = ref('')
const changelog: Ref<any> = ref({})

async function getComparison (uuid: string, option: SelectOption)  {
    changelog.value = await getChangelogWith(uuid)
    let selectedRelease = releases.value.find((r: any) => r.uuid === uuid)
    if (updatedRelease.value.sourceCodeEntryDetails && selectedRelease.sourceCodeEntryDetails) {
        gitdiff.value = 'git diff ' + updatedRelease.value.sourceCodeEntryDetails.commit + ' ' + selectedRelease.sourceCodeEntryDetails.commit
    }
    selectedReleaseId.value = uuid
}
async function getChangelogWith(uuid: string) {
    changelog.value = {}
    if (uuid) {
        let fetchRlzParams = {
            release1: updatedRelease.value.uuid,
            release2: uuid,
            org: updatedRelease.value.orgDetails.uuid,
            aggregated: aggregationType.value,
            timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone
        }
        changelog.value = await store.dispatch('fetchChangelogBetweenReleases', fetchRlzParams)
    }
    return changelog.value
}
async function fetchReleases () {
    changelog.value = {}
    const response = await graphqlClient.query({
        query: gql`
            query FetchReleases($branchID: ID!) {
                releases(branchFilter: $branchID) {
                    uuid
                    version
                    createdDate
                    sourceCodeEntryDetails {
                        uuid
                        commit
                    }
                }
            }`,
        variables: { branchID: updatedRelease.value.branchDetails.uuid }
    })
    releases.value = response.data.releases.filter((rlz: any) => rlz.uuid !== updatedRelease.value.uuid)
}
const releasesOptions: ComputedRef<any> = computed((): any => {
    return releases.value.map((r: any) => {
        return {
            'label': r.version + " - " + (new Date(r.createdDate)).toLocaleString('en-CA'),
            'value': r.uuid
        }
    })
})

// Meta
const newTagKey: Ref<string> = ref('')
const newTagValue: Ref<string> = ref('')
const releaseTagKeys: Ref<any[]> = ref([])

const releaseTagsFields: any[] = [
    {
        key: 'key',
        title: 'Key'
    },
    {
        key: 'value',
        title: 'Value'
    },
    {
        key: 'controls',
        title: 'Manage',
        render(row: any) {
            return h(
                NIcon,
                {
                    title: 'Delete Tag',
                    class: 'icons clickable',
                    size: 25,
                    onClick: () => deleteTag(row.key)
                }, () => h(Trash)
            )
        }
    }
]

// Artifact Tags editing
const showEditArtifactTagsModal: Ref<boolean> = ref(false)
const editingArtifactTags: Ref<any> = ref(null)
const newArtifactTagKey: Ref<string> = ref('')
const newArtifactTagValue: Ref<string> = ref('')

function isTagRemovable (tag: any): boolean {
    return tag.removable !== 'NO'
}

const LIFECYCLE_DECLARED_KEY = 'LIFECYCLE_DECLARED'
const LIFECYCLE_KEY = 'LIFECYCLE'

const groupedArtifactTags = computed(() => {
    if (!editingArtifactTags.value || !editingArtifactTags.value.tags) return []
    const grouped: Record<string, { key: string, values: { value: string, removable: boolean }[], removable: boolean }> = {}
    for (const t of editingArtifactTags.value.tags) {
        const rem = isTagRemovable(t)
        if (!grouped[t.key]) {
            grouped[t.key] = { key: t.key, values: [], removable: rem }
        }
        grouped[t.key].values.push({ value: t.value, removable: rem })
        if (rem) grouped[t.key].removable = true
    }
    return Object.values(grouped)
})

const artifactTagsFields: any[] = [
    {
        key: 'key',
        title: 'Key',
        render(row: any) {
            const label = row.key === LIFECYCLE_DECLARED_KEY ? 'Lifecycle (from document)' :
                row.key === LIFECYCLE_KEY ? 'Lifecycle (user)' : row.key
            return label
        }
    },
    {
        key: 'values',
        title: 'Values',
        render(row: any) {
            const chips = row.values.map((v: any) => {
                const children: any[] = [h('span', v.value)]
                if (v.removable && isWritable.value) {
                    children.push(h(NIcon, {
                        title: 'Remove this value',
                        class: 'icons clickable',
                        size: 16,
                        style: 'margin-left: 4px; vertical-align: middle;',
                        onClick: () => deleteArtifactTagValue(row.key, v.value)
                    }, () => h(Trash)))
                }
                return h('span', { style: 'display: inline-flex; align-items: center; margin-right: 8px;' }, children)
            })
            return h('div', { style: 'display: flex; flex-wrap: wrap; gap: 4px;' }, chips)
        }
    }
]

function openEditArtifactTagsModal (artifact: any) {
    editingArtifactTags.value = JSON.parse(JSON.stringify(artifact))
    newArtifactTagKey.value = ''
    newArtifactTagValue.value = ''
    showEditArtifactTagsModal.value = true
}

function findArtifactInRelease (artifactUuid: string): any | null {
    if (!updatedRelease.value) return null
    const allDetails = [
        ...(updatedRelease.value.artifactDetails || []),
        ...(updatedRelease.value.sourceCodeEntryDetails?.artifactDetails || []),
        ...(updatedRelease.value.variantDetails || []).flatMap((vd: any) =>
            (vd.outboundDeliverableDetails || []).flatMap((odd: any) => odd.artifactDetails || [])
        )
    ]
    return allDetails.find((a: any) => a.uuid === artifactUuid) || null
}

function resyncEditingArtifact () {
    if (!editingArtifactTags.value) return
    const fresh = findArtifactInRelease(editingArtifactTags.value.uuid)
    if (fresh) {
        editingArtifactTags.value = JSON.parse(JSON.stringify(fresh))
    }
}

function getRemovableTags (): any[] {
    if (!editingArtifactTags.value) return []
    return editingArtifactTags.value.tags.filter((t: any) => isTagRemovable(t))
}

async function deleteArtifactTagValue (key: string, value: string) {
    if (!editingArtifactTags.value) return
    const remaining = getRemovableTags().filter((t: any) => !(t.key === key && t.value === value))
    try {
        await store.dispatch('updateArtifactTags', {
            artifactUuid: editingArtifactTags.value.uuid,
            tags: remaining
        })
        await fetchRelease()
        resyncEditingArtifact()
        notify('success', 'Saved', 'Tag value removed.')
    } catch (err: any) {
        notify('error', 'Failed', err.message || 'Failed to remove tag value')
    }
}

async function addArtifactTag () {
    if (!editingArtifactTags.value || !newArtifactTagKey.value || !newArtifactTagValue.value) return
    const reservedKeys = new Set(
        (editingArtifactTags.value.tags || [])
            .filter((t: any) => t.removable === 'NO')
            .map((t: any) => t.key)
    )
    if (reservedKeys.has(newArtifactTagKey.value)) {
        notify('error', 'Failed', `Tag key '${newArtifactTagKey.value}' is reserved for system use and cannot be set manually.`)
        return
    }
    const existing = getRemovableTags()
    const duplicate = existing.find((t: any) => t.key === newArtifactTagKey.value && t.value === newArtifactTagValue.value)
    if (duplicate) {
        notify('error', 'Failed', 'This key-value pair already exists on the artifact')
        return
    }
    const updatedTags = [...existing, { key: newArtifactTagKey.value, value: newArtifactTagValue.value }]
    try {
        await store.dispatch('updateArtifactTags', {
            artifactUuid: editingArtifactTags.value.uuid,
            tags: updatedTags
        })
        newArtifactTagKey.value = ''
        newArtifactTagValue.value = ''
        await fetchRelease()
        resyncEditingArtifact()
        notify('success', 'Saved', 'Tag added.')
    } catch (err: any) {
        notify('error', 'Failed', err.message || 'Failed to add tag')
    }
}

const releaseHistoryFields = computed(() => [
    {
        key: 'date',
        title: 'Date',
        render: (row: any) => {
            if (row.date) return (new Date(row.date)).toLocaleString('en-CA')
        }
    },
    {
        key: 'updatedBy',
        title: 'Updated By',
        render(row: any) {
            if (row.wu) {
                // the full uuid stays reachable: a key label shows only its short id
                return h('span', { title: row.wu.lastUpdatedBy }, resolveUserById(row.wu.lastUpdatedBy, row.wu.createdType))
            }
        }
    },
    historyActionColumn,
    historyScopeColumn,
    {
        key: 'objectId',
        title: 'Event or Object Details',
        render: (row: any) => {
            // Info-icon tooltip carrying the human-readable reason
            // when the backend recorded one — typically LIFECYCLE events
            // fired by a CEL input trigger, where the trigger reason is
            // attached to the update event's `message`.
            const reasonIcon = row.message
                ? h(NTooltip, { trigger: 'hover', style: 'max-width: 480px;' }, {
                    trigger: () => h(NIcon, { class: 'icons', size: 16, style: 'margin-left: 6px; vertical-align: middle;' }, () => h(Info20Regular)),
                    default: () => row.message,
                })
                : null
            // GUARD rows record an automated promotion a guard withheld, and the message naming
            // the guard is the whole point of the row — same treatment as the trigger rows.
            if (row.rus === 'TRIGGER' || row.rus === 'INPUT_TRIGGER' || row.rus === 'GUARD') {
                const txt = row.newValue || row.objectId
                return reasonIcon ? h('span', { style: 'display: inline-flex; align-items: center;' }, [txt, reasonIcon]) : txt
            }
            if (row.rus === 'LIFECYCLE') {
                const txt = `${resolveLifecycleLabel(row.oldValue)} -> ${resolveLifecycleLabel(row.newValue)}`
                return reasonIcon ? h('span', { style: 'display: inline-flex; align-items: center;' }, [txt, reasonIcon]) : txt
            }
            // A SUPPORT_WINDOW event carries old/new values and NO objectId, so without
            // this branch it falls through to `return row.objectId` and the row renders
            // blank -- a Scope column saying the window changed, next to nothing saying
            // what it changed to. That line is what a Device Support Statement is defended
            // with, so it has to read.
            if (row.rus === 'SUPPORT_WINDOW') {
                const txt = `${formatSupportWindow(row.oldValue)} -> ${formatSupportWindow(row.newValue)}`
                return reasonIcon ? h('span', { style: 'display: inline-flex; align-items: center;' }, [txt, reasonIcon]) : txt
            }
            // Same shape as SUPPORT_WINDOW: a FDA_NARRATIVE event carries old/new values and
            // no objectId, so without this branch the row falls through to `return
            // row.objectId` and renders BLANK -- a Scope column saying the justification
            // changed, beside nothing saying anything about it.
            //
            // Lengths, never the text. The stored values are 200-character EXCERPTS, so
            // rendering them would show a sentence stopping mid-word; and this table is a
            // dense list of every change to the release, where paragraphs of regulatory prose
            // make the surrounding rows unreadable. The full current text is one panel away.
            if (row.rus === 'FDA_NARRATIVE') {
                const txt = formatNarrativeChange(row.oldValue, row.newValue)
                return reasonIcon ? h('span', { style: 'display: inline-flex; align-items: center;' }, [txt, reasonIcon]) : txt
            }
            // The displayed version (FDAW-74): old and new value in words, as text.
            if (row.rus === 'DISPLAYED_VERSION') {
                return displayedVersionHistoryText(row)
            }
            // A generated artifact bound or removed (TEA-4): named while bound, 'no longer attached' once removed (FDAW-78).
            if (row.rus === 'SYNTHETIC_ARTIFACT') {
                return syntheticHistoryText(row.objectId, syntheticArtifactDetails.value)
            }
            // A publish, re-publish or hide on TEA (TEA-5).
            if (row.rus === 'TEA_PUBLICATION') {
                return teaPublicationHistoryText(row, teaView.value)
            }
            // A regulatory submission created, resubmitted or withdrawn (TEA-30; Pro only, the scope
            // exists on Pro alone): its old and new value, the act's reason in the tooltip.
            if (row.rus === 'SUBMISSION') {
                const txt = submissionHistoryText(row)
                return reasonIcon ? h('span', { style: 'display: inline-flex; align-items: center;' }, [txt, reasonIcon]) : txt
            }
            // For artifact events from acollections, show type with info icon
            if (row.source === 'acollection' && row.artifact) {
                const art = row.artifact.artifactDetails || row.artifact
                let typeContent = art.type || row.artifact.type
                if (art.specVersion && art.serializationFormat) {
                    typeContent += ` - ${commonFunctions.formatSpecVersion(art.specVersion)} (${art.serializationFormat})`
                } else if (art.type === 'BOM' && art.bomFormat) {
                    typeContent += ` - ${art.bomFormat}`
                }
                
                // Build facts content
                const factContent: any[] = []
                factContent.push(h('li', h('span', [`UUID: ${art.uuid || row.artifact.artifactUuid}`, h(ClipboardCheck, {size: 1, class: 'icons clickable iconInTooltip', onclick: () => copyToClipboard(art.uuid || row.artifact.artifactUuid) })])))
                if (art.internalBom && art.internalBom.belongsTo) {
                    factContent.push(h('li', h('span', `Belongs To: ${belongsToLabel(art.internalBom.belongsTo)}`)))
                }
                if (art.tags && art.tags.length) art.tags.filter((t: any) => t.key !== 'COVERAGE_TYPE').forEach((t: any) => factContent.push(h('li', `${t.key}: ${t.value}`)))
                if (art.displayIdentifier) factContent.push(h('li', `Display ID: ${art.displayIdentifier}`))
                if (art.version) factContent.push(h('li', `Version: ${art.version}`))
                if (art.digestRecords && art.digestRecords.length) art.digestRecords.forEach((d: any) => factContent.push(h('li', `digest (${d.scope}): ${d.algo}:${d.digest}`)))
                if (art.downloadLinks && art.downloadLinks.length) factContent.push(h('li', 'DownloadLinks:'), h('ul', art.downloadLinks.map((dl: any) => h('li', `${dl.content}: ${dl.uri}`))))
                if (art.notes && art.notes.length) factContent.push(h('li', `notes: ${art.notes}`))
                
                return h('div', { style: 'display: flex; align-items: center; gap: 5px;' }, [
                    h('span', typeContent),
                    h(NTooltip, {
                        trigger: 'hover'
                    }, {
                        trigger: () => h(NIcon, {
                            class: 'icons',
                            size: 20
                        }, () => h(Info20Regular)),
                        default: () => h('ul', { style: 'list-style: none; padding: 0; margin: 0;' }, factContent)
                    })
                ])
            }
            // For regular release events, show objectId as before
            return row.objectId
        }
    }
])

const approvalHistoryFields = computed(() => [
    {
        key: 'date',
        title: 'Date',
        render: (row: any) => {
            if (row.date) return (new Date(row.date)).toLocaleString('en-CA')
        }
    },
    {
        key: 'updatedBy',
        title: 'Updated By',
        render(row: any) {
            if (row.wu) {
                // the full uuid stays reachable: a key label shows only its short id
                return h('span', { title: row.wu.lastUpdatedBy }, resolveUserById(row.wu.lastUpdatedBy, row.wu.createdType))
            }
        }
    },
    {
        key: 'approvalEntryName',
        title: 'Approval Entry',
        render(row: any) {
            return h('span', {
                style: 'display: inline-flex; align-items: center; gap: 6px;'
            }, [
                row.approvalEntryName || row.approvalEntry,
                h(Icon, {
                    size: '16',
                    title: `Approval Entry ID: ${row.approvalEntry || ''}`
                }, {
                    default: () => h(Info20Regular)
                })
            ])
        }
    },
    {
        key: 'approvalRoleId',
        title: 'Role ID'
    },
    {
        key: 'state',
        title: 'Approval State'
    },
    {
        key: 'comment',
        title: 'Comment',
        render(row: any) {
            // Server has already sanitised via jsoup Safelist.basic(). Render
            // as plain text rather than v-html as defence-in-depth — if the
            // sanitiser ever regresses, the worst case is a comment that
            // looks ugly, not one that runs script.
            if (!row.comment) return ''
            return h('span', { style: 'white-space: pre-wrap;' }, row.comment)
        }
    }
])

const approvalHistoryEvents = computed(() => {
    const events = release.value?.approvalEvents || []
    return [...events].sort((a: any, b: any) => {
        const dateA = a?.date ? new Date(a.date).getTime() : 0
        const dateB = b?.date ? new Date(b.date).getTime() : 0
        return dateB - dateA
    })
})

async function deleteTag (key: string) {
    updatedRelease.value.tags = updatedRelease.value.tags.filter((t: any) => (t.key !== key))
    await save()
}
async function addTag () {
    if (newTagKey.value && newTagValue.value) {
        const tpresent = updatedRelease.value.tags.filter((t: any) => (t.key === newTagKey.value))
        if (tpresent && tpresent.length) {
            notify('error', 'Failed', 'The tag with this key already exists on the release')
        } else {
            updatedRelease.value.tags.push(
                {
                    key: newTagKey.value,
                    value: newTagValue.value
                }
            )
            await save()
            newTagKey.value = ''
            newTagValue.value = ''
        }
    }
}
async function fetchReleaseKeys () {
    releaseTagKeys.value = await loadReleaseTagKeyOptions(graphqlClient, release.value?.org, isWritable.value)
}
const cloneReleaseToFsObj = ref({
    showModal: false,
    releaseUuid: '',
    version: '',
    fsName: ''
})

const cloneReleaseToFs = async function(uuid: string, version: string) {
    cloneReleaseToFsObj.value.releaseUuid = uuid
    cloneReleaseToFsObj.value.version = version
    cloneReleaseToFsObj.value.showModal = true
}
function canUserApproveForRelease(approvalId: string): boolean {
    const permissions = myUser?.permissions?.permissions || []
    const orgId = release.value?.org

    if (!orgId) return false

    // 1) Org admin or org-wide approval permission
    const orgPerm = permissions.find((p: any) =>
        p.scope === 'ORGANIZATION' && p.org === orgId && p.object === orgId
    )
    if (orgPerm?.type === 'ADMIN') return true
    if (orgPerm?.approvals?.includes(approvalId)) return true

    // 2) Perspective-scoped approval permission for current perspective
    const currentPerspective = store.getters.myperspective
    if (currentPerspective && currentPerspective !== 'default') {
        const perspectivePerm = permissions.find((p: any) =>
            p.scope === 'PERSPECTIVE' && p.org === orgId && p.object === currentPerspective
        )
        if (perspectivePerm?.approvals?.includes(approvalId)) return true
    }

    // 3) Component-scoped approval permission for this release's component
    const componentId = updatedRelease.value?.componentDetails?.uuid || release.value?.componentDetails?.uuid
    if (componentId) {
        const componentPerm = permissions.find((p: any) =>
            p.scope === 'COMPONENT' && p.org === orgId && p.object === componentId
        )
        if (componentPerm?.approvals?.includes(approvalId)) return true
    }

    return false
}
const createFsFromRelease = async function(){
    const gqlResp: any = await graphqlClient.mutate({
        mutation: gql`
            mutation createFeatureSetFromRelease($featureSetName: String!, $releaseUuid: ID!) {
                createFeatureSetFromRelease(featureSetName: $featureSetName, releaseUuid: $releaseUuid)
                {
                    ${graphqlQueries.BranchGql}
                }
            }
        `,
        variables: {
            featureSetName: cloneReleaseToFsObj.value.fsName,
            releaseUuid: cloneReleaseToFsObj.value.releaseUuid
        },
        fetchPolicy: 'no-cache'
    })
    cloneReleaseToFsObj.value.showModal = false
    cloneReleaseToFsObj.value.releaseUuid = ''
    cloneReleaseToFsObj.value.fsName = ''
    cloneReleaseToFsObj.value.version = ''
    notify('success', 'Success', 'Redirecting to new ' + words.value.branchFirstUpper)
    router.push({
        name: 'ProductsOfOrg',
        params: {
            orguuid: gqlResp.data.createFeatureSetFromRelease.org,
            compuuid: gqlResp.data.createFeatureSetFromRelease.component,
            branchuuid: gqlResp.data.createFeatureSetFromRelease.uuid
        }
    })
    
    //redirect to created fs
}

const releaseApprovalTableFields: ComputedRef<DataTableColumns<any>> = computed((): DataTableColumns<any> => {
    const fields: DataTableColumns<any> = [
        {
            key: 'approvalName',
            title: 'Approval Name'
        }
    ]
    Object.keys(availableApprovalIds.value).forEach(aid => {
        fields.push({
            key: aid,
            title: availableApprovalIds.value[aid],
            render: (row: any) => {
                if (row[aid]) {
                    const votingClosed = isVotingClosed(updatedRelease.value?.lifecycle || release.value?.lifecycle)
                    let isDisabled = votingClosed || !canUserApproveForRelease(aid)
                    if (!isDisabled) {
                        isDisabled = isLockedByOwnVote(entryRequirementRoles.value[row.uuid] || [],
                            givenApprovals.value[row.uuid], approvalMatrixCheckboxes.value[row.uuid], aid)
                    }
                    const isDisapproved = approvalMatrixCheckboxes.value[row.uuid] ? approvalMatrixCheckboxes.value[row.uuid][aid] === 'DISAPPROVED' : false
                    const isApproved = approvalMatrixCheckboxes.value[row.uuid] ? approvalMatrixCheckboxes.value[row.uuid][aid] === 'APPROVED' : false
                    // Machine-readable cell state for the test harness.
                    const approvalState = isApproved ? 'APPROVED' : (isDisapproved ? 'DISAPPROVED' : 'UNSET')
                    // A vote already saved on the server (as opposed to a local,
                    // not-yet-saved click) - rendered locked rather than editable.
                    const isSubmitted = givenApprovals.value[row.uuid]?.[aid]?.length > 0
                    // Segmented approve / reject control. Selection is carried by a
                    // solid fill and a white glyph rather than by the glyph's colour
                    // alone: two same-sized outline glyphs differing only in hue read
                    // as decoration, are easy to mistake for each other, and are
                    // exactly the red/green pair colour-blind users cannot separate.
                    const segment = (active: boolean, kind: 'approve' | 'reject') => {
                        const activeBg = kind === 'approve' ? '#18a058' : '#d03050'
                        const activeBorder = kind === 'approve' ? '#0f7a42' : '#a82741'
                        // Pending (clicked, unsaved) is filled but dashed, so it reads
                        // as "not committed yet"; the Save Approvals button confirms it.
                        const border = active
                            ? `${isSubmitted ? '1px solid' : '2px dashed'} ${activeBorder}`
                            : '1px solid #dcdee2'
                        const base = [
                            'display: inline-flex', 'align-items: center', 'justify-content: center',
                            'width: 34px', 'height: 26px', 'box-sizing: border-box',
                            `border: ${border}`,
                            kind === 'approve' ? 'border-radius: 4px 0 0 4px' : 'border-radius: 0 4px 4px 0',
                            kind === 'reject' ? 'margin-left: -1px' : '',
                            `background: ${active ? activeBg : '#fff'}`,
                            `color: ${active ? '#fff' : '#9aa0a6'}`,
                            isDisabled ? 'cursor: not-allowed' : 'cursor: pointer',
                            // Locked cells stay fully legible; only the affordance is
                            // removed. Unset-and-locked is the one case that dims.
                            isDisabled && !active ? 'opacity: 0.45' : ''
                        ].filter(Boolean).join('; ')
                        const label = kind === 'approve' ? 'Approve' : 'Disapprove'
                        const lockedTitle = active
                            ? `${kind === 'approve' ? 'Approved' : 'Disapproved'}${isSubmitted ? ' (saved)' : ''}`
                            : (votingClosed ? VOTING_CLOSED_TITLE : `${label} - not available to you`)
                        const title = isDisabled
                            ? lockedTitle
                            : (active ? `Your ${label.toLowerCase()} is pending - click to clear` : label)
                        return h('span', {
                            style: base,
                            title,
                            role: 'button',
                            'aria-label': label,
                            'aria-pressed': String(active),
                            'data-testid': `approval-${kind === 'approve' ? 'approve' : 'disapprove'}-${row.uuid}-${aid}`,
                            'data-state': approvalState,
                            'data-submitted': String(isSubmitted),
                            onClick: () => {
                                if (isDisabled) return
                                const target = kind === 'approve' ? 'APPROVED' : 'DISAPPROVED'
                                updateMatrixCheckbox(active ? 'UNSET' : target, {uuid: row.uuid, approval: aid})
                            }
                        }, [h(NIcon, { size: 16 }, () => h(kind === 'approve' ? Check : X))])
                    }
                    const checkBoxEl = h('span',
                        {
                            style: 'display: inline-flex; align-items: center;',
                            'data-testid': `approval-cell-${row.uuid}-${aid}`,
                            'data-state': approvalState
                        },
                        [segment(isApproved, 'approve'), segment(isDisapproved, 'reject')]
                    )
                    // Add Admin Override icon for org admins on DRAFT releases when approval is already given.
                    // Uses the component-level isOrgAdmin computed (the same one the
                    // approved-environments override uses) rather than re-deriving it
                    // here: the local copy shadowed it and matched only a literal
                    // ORGANIZATION-scoped ADMIN row, so an admin holding the permission
                    // through a user group saw no override control at all.
                    const isDraft = updatedRelease.value?.lifecycle === 'DRAFT' || release.value?.lifecycle === 'DRAFT'
                    const showOverrideIcon = isOrgAdmin.value && isDraft && isDisabled && isSubmitted
                    
                    const elements = [checkBoxEl]
                    const others = othersApprovalVotes.value[row.uuid]?.[aid]
                    if (others && (others.APPROVED || others.DISAPPROVED)) {
                        const parts = []
                        if (others.APPROVED) parts.push(`${others.APPROVED} approved`)
                        if (others.DISAPPROVED) parts.push(`${others.DISAPPROVED} disapproved`)
                        elements.push(h('span', {
                            style: 'font-size: 11px; color: #888; margin-left: 6px;',
                            'data-testid': `approval-others-${row.uuid}-${aid}`
                        }, `others: ${parts.join(', ')}`))
                    }
                    if (showOverrideIcon) {
                        const overrideIcon = h(NIcon, {
                            class: 'clickable',
                            size: 18,
                            title: 'Admin Override - Clear approval to allow changes',
                            style: 'color: #f0a020; margin-left: 4px;',
                            onClick: () => {
                                // Clear the given approval to allow editing
                                if (givenApprovals.value[row.uuid] && givenApprovals.value[row.uuid][aid]) {
                                    // Create new object to trigger reactivity
                                    const newGivenApprovals = {...givenApprovals.value}
                                    if (newGivenApprovals[row.uuid]) {
                                        newGivenApprovals[row.uuid] = {...newGivenApprovals[row.uuid]}
                                        delete newGivenApprovals[row.uuid][aid]
                                    }
                                    givenApprovals.value = newGivenApprovals
                                }
                                // Reset the checkbox state
                                if (approvalMatrixCheckboxes.value[row.uuid]) {
                                    approvalMatrixCheckboxes.value[row.uuid][aid] = 'UNSET'
                                }
                            }
                        }, () => h(Edit))
                        elements.push(overrideIcon)
                    }
                    return h(NSpace, {}, () => elements)
                } else {
                    return h('div')
                }
            }
        })
    })
    fields.push({
        key: 'comment',
        title: 'Comment (optional)',
        width: 280,
        render: (row: any) => {
            // Only show the comment editor when at least one role in this row
            // has a pending change — otherwise the textarea is dead weight.
            const matrixForRow = approvalMatrixCheckboxes.value[row.uuid] || {}
            const givenForRow = givenApprovals.value[row.uuid] || {}
            const hasPending = Object.keys(matrixForRow).some(rid =>
                matrixForRow[rid] !== 'UNSET' && !givenForRow[rid])
            if (!hasPending) return h('span', { style: 'color:#999; font-size: 12px;' }, '—')
            return h(NInput, {
                value: approvalRowComments.value[row.uuid] || '',
                'onUpdate:value': (v: string) => { approvalRowComments.value[row.uuid] = v },
                type: 'textarea',
                placeholder: 'Optional comment (≤4000 chars)',
                autosize: { minRows: 2, maxRows: 4 },
                maxlength: 4000,
                showCount: true
            })
        }
    })
    return fields
})

function updateMatrixCheckbox (state: string, row: any) {
    approvalMatrixCheckboxes.value[row.uuid][row.approval] = state
}

const approvalRowKey = (row: any) => row.uuid

const releaseApprovalTableData: ComputedRef<any[]> = computed((): any[] => {
    let approvalData : any[] = []
    if (approvalEntries.value) {
        approvalData = approvalEntries.value.map((ae: any) => {
            const aeObj: any= {
                uuid: ae.uuid,
                approvalName: ae.approvalName

            }
            ae.approvalRequirements.forEach((ar: any) => {
                resolveApprovalRoles(ar).forEach(role => { aeObj[role.id] = true })
            })
            return aeObj
        })
    }
    return approvalData
})

const purl: ComputedRef<string | undefined> = computed((): string | undefined => {
    let purl = undefined
    if (release.value && release.value.identifiers && release.value.identifiers.length) {
        const purlObj = release.value.identifiers.find((id: any) => id.idType === 'PURL')
        if (purlObj) {
            purl = purlObj.idValue
        }
    }
    return purl
})

const artifactsRowKey = (row: any) => row.uuid
const parentReleaseRowKey = (row: any) => row.release

function renderArtifactTypeColumn (row: any) {
    let content = row.type
    if (row.type === 'SAFETY_CONTEXT') {
        content = 'Safety Context'
    }
    if (row.specVersion && row.serializationFormat) {
        content += ` - ${commonFunctions.formatSpecVersion(row.specVersion)} (${row.serializationFormat})`
    } else if (row.type === 'BOM') {
        content += ` - ${row.bomFormat}`
    }
    const els: any[] = [h('span', content)]
    if (row.tags && row.tags.length) {
        const coverageTypeTags = row.tags.filter((t: any) => t.key === 'COVERAGE_TYPE')
        coverageTypeTags.forEach((t: any) => {
            const color = constants.ArtifactCoverageTypeColors[t.value] || '#999'
            const label = constants.ArtifactCoverageTypes.find((p: any) => p.value === t.value)?.label || t.value
            els.push(h(NTag, { size: 'small', bordered: true, style: `margin-left: 6px; color: ${color}; border-color: ${color};`, round: true }, () => label))
        })
        row.tags.filter((t: any) => t.key === 'LIFECYCLE_DECLARED').forEach((t: any) => {
            const baseColor = constants.ArtifactLifecycleTypeColors[t.value] || '#6366f1'
            const lighterColor = baseColor + '80'
            const lcLabel = constants.ArtifactLifecycleTypes.find((p: any) => p.value === t.value)?.label || t.value
            const tag = h(NTag, { size: 'small', bordered: true, style: `margin-left: 6px; color: ${lighterColor}; border-color: ${lighterColor};`, round: true }, () => lcLabel)
            els.push(h(NTooltip, { trigger: 'hover' }, {
                trigger: () => tag,
                default: () => 'Document Declared'
            }))
        })
        row.tags.filter((t: any) => t.key === 'LIFECYCLE').forEach((t: any) => {
            const lcColor = constants.ArtifactLifecycleTypeColors[t.value] || '#8b5cf6'
            const lcLabel = constants.ArtifactLifecycleTypes.find((p: any) => p.value === t.value)?.label || t.value
            const tag = h(NTag, { size: 'small', bordered: true, style: `margin-left: 6px; color: ${lcColor}; border-color: ${lcColor};`, round: true }, () => lcLabel)
            els.push(h(NTooltip, { trigger: 'hover' }, {
                trigger: () => tag,
                default: () => 'User Declared'
            }))
        })
    }
    const snapshotTypeTag = row.tags?.find((t: any) => t.key === 'VDR_SNAPSHOT_TYPE')
    if (snapshotTypeTag) {
        const snapshotType: string = snapshotTypeTag.value
        const snapshotValueTag = row.tags?.find((t: any) => t.key === 'VDR_SNAPSHOT_VALUE')
        const rawValue: string = snapshotValueTag?.value || ''
        let triggerLabel: string
        if (snapshotType === 'APPROVAL') {
            triggerLabel = rawValue ? 'Approval: ' + rawValue : 'Approval'
        } else if (snapshotType === 'LIFECYCLE') {
            triggerLabel = 'Lifecycle: ' + rawValue.replace(/_/g, ' ').replace(/\b\w/g, (c: string) => c.toUpperCase())
        } else {
            triggerLabel = 'Date'
        }
        const createdStr = row.createdDate ? new Date(row.createdDate).toLocaleString() : ''
        const tooltipContent = h('div', [
            h('div', `Trigger: ${triggerLabel}`),
            createdStr ? h('div', `Created: ${createdStr}`) : null
        ])
        const snapshotTag = h(NTag, { size: 'small', bordered: true, style: 'margin-left: 6px; color: #0ea5e9; border-color: #0ea5e9;', round: true }, () => 'Snapshot')
        els.push(h(NTooltip, { trigger: 'hover' }, {
            trigger: () => snapshotTag,
            default: () => tooltipContent
        }))
    }
    return h('div', { style: 'display: flex; align-items: center; flex-wrap: wrap;' }, els)
}

function renderArtifactBelongsToColumn (row: any) {
    const els: any[] = [
        h('span', belongsToLabel(row.belongsTo))
    ]
    if (row.belongsToId) {
        els.push(
            h(NTooltip, {
                trigger: 'hover'
            }, {trigger: () => h(NIcon,
                {
                    class: 'icons',
                    size: 25,
                }, () => h(Info20Regular)),
            default: () =>  h('div', row.belongsToId)
            }
            )
        )
    }
    return h('div', els)
}

function renderArtifactFactsColumn (row: any) {
    const factContent: any[] = []
    factContent.push(h('li', h('span', [`UUID: ${row.uuid}`, h(ClipboardCheck, {size: 1, class: 'icons clickable iconInTooltip', onclick: () => copyToClipboard(row.uuid) })])))
    row.tags.filter((t: any) => t.key !== 'COVERAGE_TYPE').forEach((t: any) => factContent.push(h('li', `${t.key}: ${t.value}`)))
    if (row.displayIdentifier) factContent.push(h('li', `Display ID: ${row.displayIdentifier}`))
    if (row.version) factContent.push(h('li', `Version: ${row.version}`))
    if (row.digestRecords && row.digestRecords.length) row.digestRecords.forEach((d: any) => factContent.push(h('li', `digest (${d.scope}): ${d.algo}:${d.digest}`)))
    if (row.downloadLinks && row.downloadLinks.length) factContent.push(h('li', 'DownloadLinks:'), h('ul', row.downloadLinks.map((dl: DownloadLink) => h('li', `${dl.content}: ${dl.uri}`))))
    if (row.notes && row.notes.length) factContent.push(h('li', `notes: ${row.notes}`))
    if (row.metrics && row.metrics.firstScanned) factContent.push(h('li', `first scanned: ${new Date(row.metrics.firstScanned).toLocaleString('en-Ca')}`))
    if (row.metrics && row.metrics.lastScanned) factContent.push(h('li', `last scanned: ${new Date(row.metrics.lastScanned).toLocaleString('en-Ca')}`))
    if (row.metrics && row.metrics.notScannable) factContent.push(h('li', { 'data-testid': 'artifact-not-scannable-fact' }, `No scannable components: ${notScannableTitle(row.metrics.notScannable)}`))
    if (row.metrics && row.metrics.dtrackSubmissionFailed) factContent.push(h('li', { style: 'color: red;' }, 'DependencyTrack submission failed'))
    if (row.metrics && row.metrics.dtrackSubmissionFailed && row.metrics.dtrackSubmissionFailureReason) factContent.push(h('li', { style: 'color: red;' }, `DependencyTrack failure reason: ${row.metrics.dtrackSubmissionFailureReason}`))
    if (row.metrics && row.metrics.dtrackSubmissionAttempts > 0) factContent.push(h('li', `DependencyTrack submission attempts: ${row.metrics.dtrackSubmissionAttempts}`))
    if (row.metrics && row.metrics.dtrackFetchStatus === 'FAILED') factContent.push(h('li', { style: 'color: red;' }, 'DependencyTrack vuln-scan refresh failed'))
    if (row.metrics && row.metrics.dtrackFetchStatus === 'FAILED' && row.metrics.dtrackFetchFailureReason) factContent.push(h('li', { style: 'color: red;' }, `DependencyTrack refresh failure reason: ${row.metrics.dtrackFetchFailureReason}`))
    if (row.metrics && row.metrics.dtrackFetchFailureCount > 0) factContent.push(h('li', `DependencyTrack refresh failure count: ${row.metrics.dtrackFetchFailureCount}`))
    if (row.metrics && row.metrics.dtrackFetchSkipUntil) factContent.push(h('li', `DependencyTrack next refresh attempt: ${new Date(row.metrics.dtrackFetchSkipUntil).toLocaleString('en-Ca', { hour12: false })}`))
    if (row.artifactDetails && row.artifactDetails.length) {
        row.artifactDetails.forEach((ad: any) => {
            const adChildren: any[] = [h('span', `${ad.type}: `), h('a', {class: 'clickable', onClick: () => downloadArtifact(ad, true)}, 'download')]
            if (ad.tags && ad.tags.length) {
                ad.tags.filter((t: any) => t.key && t.key.startsWith('io.reliza')).forEach((t: any) => {
                    adChildren.push(h('span', ` | ${t.key}: ${t.value}`))
                })
            }
            factContent.push(h('li', {}, adChildren))
        })
    }
    if (row.type === 'SAFETY_CONTEXT' && row.importSummary) {
        const sum = row.importSummary
        factContent.push(h('li', `Safety levels: ${sum.statementsTotal ?? 0} (auto-accepted ${sum.proposalsAutoAccepted ?? 0}, `
            + `staged ${sum.proposalsCreated ?? 0}, unmatched ${sum.statementsUnmatched ?? 0}, `
            + `errored ${sum.statementsErrored ?? 0}). Declared by the issuer; not verified by ReARM.`))
        if (sum.errorMessages && sum.errorMessages.length) {
            factContent.push(h('li', 'Import messages:'), h('ul', sum.errorMessages.map((m: string) => h('li', m))))
        }
    }
    return h('div', [
        h(NTooltip, {
            trigger: 'hover',
            contentStyle: 'max-width: 900px; white-space: normal; word-break: break-word;'
        }, {trigger: () => h(NIcon,
            {
                class: 'icons',
                size: 25,
            }, () => h(Info20Regular)),
        default: () =>  h('ul', factContent)
        }
        )
    ])
}

function renderArtifactVulnerabilitiesColumn (row: any) {
    let els: any[] = []
    // Gate on firstScanned (not lastScanned) so the circles agree with the
    // DTrack badge from renderDtrackPill. lastScanned was the legacy gate,
    // but pre-firstScanned-bridge artifact rows (last polled before commit
    // 7fe729c7) have lastScanned set with firstScanned null — the badge
    // says "Scanning…" while the circles rendered zeros, which read as
    // "scan complete, no findings" instead of "scan not yet complete".
    // A not-scannable marker (TPF-127) also gates them off: such an artifact has no findings because nothing was scanned.
    if (row.metrics && row.metrics.firstScanned && !row.metrics.notScannable) {
        const dependencyTrackProject = row.metrics.dependencyTrackFullUri ? row.metrics.dependencyTrackFullUri.split('/').pop() : undefined
        const criticalEl = h('div', {title: 'Criticial Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.CRITICAL}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, 'CRITICAL', ['Vulnerability', 'Weakness'])}, row.metrics.critical)
        const highEl = h('div', {title: 'High Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.HIGH}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, 'HIGH', ['Vulnerability', 'Weakness'])}, row.metrics.high)
        const medEl = h('div', {title: 'Medium Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.MEDIUM}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, 'MEDIUM', ['Vulnerability', 'Weakness'])}, row.metrics.medium)
        const lowEl = h('div', {title: 'Low Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.LOW}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, 'LOW', ['Vulnerability', 'Weakness'])}, row.metrics.low)
        const unassignedEl = h('div', {title: 'Vulnerabilities with Unassigned Severity', class: 'circle', style: `background: ${constants.VulnerabilityColors.UNASSIGNED}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, 'UNASSIGNED', ['Vulnerability', 'Weakness'])}, row.metrics.unassigned)
        els = [h(NSpace, {size: 1}, () => [criticalEl, highEl, medEl, lowEl, unassignedEl])]
    }
    if (!els.length) els = [h('div'), 'N/A']
    return els
}

function renderArtifactViolationsColumn (row: any) {
    let els: any[] = []
    // Same gate as renderArtifactVulnerabilitiesColumn — see comment there.
    if (row.metrics && row.metrics.firstScanned && !row.metrics.notScannable) {
        const dependencyTrackProject = row.metrics.dependencyTrackFullUri ? row.metrics.dependencyTrackFullUri.split('/').pop() : undefined
        const licenseEl = h('div', {title: 'Licensing Policy Violations', class: 'circle', style: `background: ${constants.ViolationColors.LICENSE}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, '', 'Violation')}, row.metrics.policyViolationsLicenseTotal)
        const securityEl = h('div', {title: 'Security Policy Violations', class: 'circle', style: `background: ${constants.ViolationColors.SECURITY}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, '', 'Violation')}, row.metrics.policyViolationsSecurityTotal)
        const operationalEl = h('div', {title: 'Operational Policy Violations', class: 'circle', style: `background: ${constants.ViolationColors.OPERATIONAL}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilities(row.uuid, dependencyTrackProject, '', 'Violation')}, row.metrics.policyViolationsOperationalTotal)
        els = [h(NSpace, {size: 1}, () => [licenseEl, securityEl, operationalEl])]
    }
    if (!els.length) els = [h('div'), 'N/A']
    return els
}

function renderArtifactDtrackActions (row: any, els: any[]) {
    if (row.metrics && row.metrics.dependencyTrackFullUri) {
        const dtrackElIcon = h(NIcon,
            {
                title: 'Open Dependency-Track Project in New Window',
                class: 'icons clickable',
                size: 25
            }, () => h(Link))
        const dtrackUri = row.metrics.dependencyTrackFullUri
        const dtrackUrl = new URL(dtrackUri)
        const dtrackLoginUrl = `${dtrackUrl.origin}/login?redirect=${encodeURIComponent(dtrackUrl.pathname)}`
        els.push(h('a', {target: '_blank', href: dtrackLoginUrl}, dtrackElIcon))
    }
    if (row.type === 'BOM') {
        if (userPermission.value === 'ADMIN') {
            els.push(h(NIcon,
                {
                    title: 'Trigger Enrichment',
                    class: 'icons clickable',
                    size: 25,
                    onClick: () => triggerEnrichment(row.uuid)
                }, () => h(UpCircleOutlined)))
        }
    }
}

/**
 * Per-artifact status pills (Enrichment + DTrack). Hidden for non-BOM
 * artifacts, since neither pipeline runs on them. DTrack pill respects the
 * org-wide configured-integrations check: a "Pending" pill in an org that
 * never wired DTrack up would be misleading, so we render "Not configured"
 * (grey) instead.
 */
function renderArtifactStatusColumn (row: any) {
    const pills: any[] = []
    if (row?.type === 'BOM') {
        pills.push(renderEnrichmentPill(row))
        if (row.fileNotScanned) {
            // A document's own file: no Dependency-Track pill, which would wait for a submission that never comes.
            pills.push(h(NTag, { type: 'default', size: 'small', round: true, title: 'Files of a document component are not scanned', 'data-testid': 'artifact-not-scanned' }, () => 'Not scanned'))
        } else {
            pills.push(renderDtrackPill(row))
        }
    }
    if (!pills.length) return h('span', '—')
    return h(NSpace, { size: 4, vertical: false, wrap: true }, () => pills)
}

function renderEnrichmentPill (row: any): any {
    const status = row?.enrichmentStatus
    if (!status) return null
    let type: 'success' | 'warning' | 'error' | 'default' = 'default'
    let label = 'Enrichment'
    let title = 'BOM enrichment status'
    let heldForBear = false
    switch (status) {
    case 'COMPLETED': type = 'success'; label = 'Enriched'; title = 'BOM enrichment completed'; break
    case 'PENDING':
        // FDAW-540: the org's SBOMs are held for BEAR that is not set up.
        if (bearHold.value === true) {
            type = 'warning'; label = BEAR_HOLD_LABEL; title = BEAR_HOLD_TITLE; heldForBear = true
        } else {
            type = 'warning'; label = 'Enriching…'; title = 'BOM enrichment in progress'
        }
        break
    case 'FAILED': type = 'error'; label = 'Enrichment failed'; title = 'BOM enrichment failed; check rebom logs'; break
    case 'SKIPPED': type = 'default'; label = 'Enrichment skipped'; title = 'BOM enrichment skipped (excluded by config)'; break
    }
    if (heldForBear) return h(NTag, { type, size: 'small', round: true, title, 'data-testid': 'artifact-enrichment-waits-for-bear' }, () => label)
    return h(NTag, { type, size: 'small', round: true, title }, () => label)
}

function renderChildScanStatusBadge (status: ReleaseScanStatus): any {
    // Same color rule as the home-page widgets and BranchView: red for a
    // rejected release whose scan will never run, orange for the
    // BOM-enrichment stage, grey for a release with nothing to scan,
    // yellow for everything else (DTrack-pending,
    // scan-pending). Keeps the parent-release table's pre-scan child rows in
    // sync with the rest of the UI instead of falling back to zeroed circles.
    const bg = scanBadgeBackground(status)
    return h('span', {
        title: status.title,
        style: `display: inline-block; padding: 2px 10px; border-radius: 12px; background: ${bg}; color: white; font-size: 0.8em; white-space: nowrap;`
    }, status.label)
}

function renderDtrackPill (row: any): any {
    if (!dtrackConfigured.value) {
        return h(NTag, {
            type: 'default',
            size: 'small',
            round: true,
            title: 'Dependency-Track integration is not configured for this organization'
        }, () => 'DTrack: not configured')
    }
    const m = row?.metrics || {}
    if (m.dtrackSubmissionFailed) {
        const reason = m.dtrackSubmissionFailureReason ? `: ${m.dtrackSubmissionFailureReason}` : ''
        return h(NTag, { type: 'error', size: 'small', round: true, title: `DependencyTrack submission failed${reason}` }, () => 'Scan failed')
    }
    // Fetch-side failure: BOM was successfully submitted (we have a DT project) but
    // the backend couldn't read vulnerabilities back. If firstScanned exists, the
    // artifact still has a previous good scan's data — make it explicit that the
    // numbers below are stale, not authoritative.
    if (m.dtrackFetchStatus === 'FAILED') {
        const reason = m.dtrackFetchFailureReason ? `: ${m.dtrackFetchFailureReason}` : ''
        const retryAt = m.dtrackFetchSkipUntil
            ? ` — next retry at ${new Date(m.dtrackFetchSkipUntil).toLocaleString('en-Ca', { hour12: false })}`
            : ''
        const stale = m.lastScanned
            ? ` (showing stale data from ${new Date(m.lastScanned).toLocaleString('en-Ca', { hour12: false })})`
            : ''
        const label = m.firstScanned ? 'Scan refresh failed' : 'Scan fetch failed'
        return h(NTag, { type: 'error', size: 'small', round: true, title: `DependencyTrack fetch failed${reason}${retryAt}${stale}` }, () => label)
    }
    if (m.notScannable) {
        return h(NTag, { type: 'default', size: 'small', round: true, title: notScannableTitle(m.notScannable), 'data-testid': 'artifact-not-scannable' }, () => 'No scannable components')
    }
    if (m.firstScanned) {
        return h(NTag, { type: 'success', size: 'small', round: true, title: 'Dependency-Track scan complete' }, () => 'Scan done')
    }
    // FDAW-526: a stored key refusal stops both the submission and the results read.
    const blocked = scanBlockedText(dtrackKeyState.value)
    if (m.dependencyTrackFullUri) {
        if (blocked) return h(NTag, { type: 'error', size: 'small', round: true, title: blocked, 'data-testid': 'artifact-dtrack-key-refused' }, () => 'Scan blocked')
        return h(NTag, { type: 'warning', size: 'small', round: true, title: 'Submitted to Dependency-Track, awaiting scan results' }, () => 'Scanning…')
    }
    // A rejected release's artifacts are never submitted — a "pending" pill
    // would wait forever, so say what actually happened.
    if (updatedRelease.value?.lifecycle === 'REJECTED') {
        return h(NTag, { type: 'error', size: 'small', round: true, title: 'Release was rejected — the scan will not run for this release' }, () => 'Release rejected')
    }
    if (blocked) return h(NTag, { type: 'error', size: 'small', round: true, title: blocked, 'data-testid': 'artifact-dtrack-key-refused' }, () => 'Scan blocked')
    return h(NTag, { type: 'warning', size: 'small', round: true, title: 'Awaiting Dependency-Track submission' }, () => 'Scan pending')
}

/**
 * The Download icon and, for a downloadable BOM, the Score SBOM icon beside it (SCORE-6). One
 * helper for both artifact tables so their rows cannot drift; the score follows exactly the
 * download's condition plus type BOM, and the backend enforces the download permission.
 * And, while the server answers the scan-status query, the Explain scan status icon.
 */
function renderArtifactActionIcons (row: any): any[] {
    const els: any[] = []
    const isDownloadable = row.tags.find((t: any) => t.key === 'downloadableArtifact' && t.value === "true")
    if (!isDownloadable) return els
    els.push(h(NIcon, { title: 'Download Artifact', class: 'icons clickable', size: 25, onClick: () => openDownloadArtifactModal(row) }, () => h(Download)))
    if (row.type === 'BOM') {
        els.push(h(NIcon, { title: 'Score SBOM', class: 'icons clickable', size: 25, 'data-testid': 'artifact-sbom-score', onClick: () => openSbomScoreModal(row) }, () => h(ReportAnalytics)))
        if (scanStatusSupported.value !== false && !row.fileNotScanned) {
            els.push(h(NIcon, { title: 'Explain scan status', class: 'icons clickable', size: 25, 'data-testid': 'artifact-scan-status', onClick: () => openScanStatusModal(row) }, () => h(Stethoscope)))
        }
    }
    return els
}

const artifactsTableFields: DataTableColumns<any> = [
    { key: 'type', title: 'Type', render: renderArtifactTypeColumn },
    { key: 'artBelongsTo', title: 'Belongs To', render: renderArtifactBelongsToColumn },
    { key: 'facts', title: 'Facts', render: renderArtifactFactsColumn },
    { key: 'status', title: 'Status', render: renderArtifactStatusColumn },
    { key: 'vulnerabilities', title: 'Vulnerabilities & Weaknesses', render: renderArtifactVulnerabilitiesColumn },
    { key: 'violations', title: 'Policy Violations', render: renderArtifactViolationsColumn },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            let els: any[] = renderArtifactActionIcons(row)
            // An artifact of the ingested snapshot is read-only: the three actions that would change it are left out.
            const ingested = isSnapshotArtifact(row.uuid, snapshotArtifacts.value)
            if (ingested) els.push(h(NTag, { size: 'small', type: 'info', title: 'Part of the ingested snapshot: read-only', 'data-testid': 'artifact-ingested' }, () => 'Ingested'))
            if (!ingested) els.push(h(NIcon, { title: 'Upload New Artifact Version', class: 'icons clickable', size: 25, onClick: () => uploadNewBomVersion(row) }, () => h(Edit)))
            if (!ingested && isWritable.value) els.push(h(NIcon, { title: 'Edit Artifact Tags', class: 'icons clickable', size: 25, onClick: () => openEditArtifactTagsModal(row) }, () => h(Tag)))
            renderArtifactDtrackActions(row, els)
            // Add delete icon for Draft releases
            if (!ingested && release.value.lifecycle === 'DRAFT' && row.belongsTo === 'Release') {
                els.push(h(NIcon, { title: 'Delete Artifact from Release', class: 'icons clickable', size: 25, onClick: () => deleteArtifactFromRelease(row.uuid) }, () => h(Trash)))
            }
            if (!els.length) els.push(h('span', 'N/A'))
            return h('div', els)
        }
    }
]

// Generated artifacts are owned by the generator that wrote them: no upload, tag edit, delete or
// Dependency-Track action, whatever isWritable says. Download through the existing endpoints only.
const generatedArtifactsTableFields: DataTableColumns<any> = [
    { key: 'type', title: 'Type', render: renderArtifactTypeColumn },
    { key: 'facts', title: 'Facts', render: renderArtifactFactsColumn },
    // Not renderArtifactStatusColumn: its Dependency-Track pill would read "Scan pending" forever
    // for a document that is never submitted as inventory.
    { key: 'status', title: 'Status', render: () => h(NTag, { size: 'small', round: true, title: 'Generated by ReARM for this release; not scanned as inventory' }, () => 'Generated') },
    {
        key: 'generatedFor',
        title: 'Generated for',
        // what the generator wrote the artifact for: a TEA publication (and its profile) or a regulatory
        // submission (its kind, version and part); blank when the tags name neither
        render: (row: any) => {
            const o = generatedArtifactOrigin(row, packagePartsMap.value, releaseUuid.value)
            if (!o) return ''
            // FDAW-24 3.9: a package part links to its package page (a same-path link: the query watch opens the tab)
            return h('div', { 'data-testid': 'generated-artifact-origin' }, [
                h('div', h('strong', o.link ? h(RouterLink, { to: o.link, 'data-testid': 'generated-artifact-package-link' },
                    () => o.title) : o.title)),
                ...o.details.map(d => h('div', d.label + ': ' + d.value))
            ])
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            const isDownloadable = row.tags.find((t: any) => t.key === 'downloadableArtifact' && t.value === "true")
            if (!isDownloadable) return h('span', 'N/A')
            // a generated artifact is never augmented: straight to the raw download, no augmented-or-raw dialog
            const ref = generatedArtifactDownloadRef(row)
            if (!ref) return h('span', { class: 'text-muted', title: 'No integer artifact version recorded' }, 'N/A')
            const mediaType = row.tags.find((t: any) => t.key === 'mediaType')?.value
            return h('div', [h(NIcon, { title: 'Download ' + ref.fileName, 'aria-label': 'Download ' + ref.fileName, class: 'icons clickable', size: 25,
                'data-testid': 'generated-artifact-download', onClick: () => downloadRawArtifactRef(ref, mediaType) }, () => h(Download))])
        }
    }
]

const underlyingArtifactsTableFields: DataTableColumns<any> = [
    { key: 'type', title: 'Type', render: renderArtifactTypeColumn },
    { key: 'artBelongsTo', title: 'Belongs To', render: renderArtifactBelongsToColumn },
    { key: 'facts', title: 'Facts', render: renderArtifactFactsColumn },
    { key: 'status', title: 'Status', render: renderArtifactStatusColumn },
    { key: 'vulnerabilities', title: 'Vulnerabilities & Weaknesses', render: renderArtifactVulnerabilitiesColumn },
    { key: 'violations', title: 'Policy Violations', render: renderArtifactViolationsColumn },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            let els: any[] = renderArtifactActionIcons(row)
            if (isWritable.value) els.push(h(NIcon, { title: 'Edit Artifact Tags', class: 'icons clickable', size: 25, onClick: () => openEditArtifactTagsModal(row) }, () => h(Tag)))
            renderArtifactDtrackActions(row, els)
            if (!els.length) els.push(h('span', 'N/A'))
            return h('div', els)
        }
    }
]

const deliverableTableFields: DataTableColumns<any> = [
    {
        key: 'displayIdentifier',
        title: 'Display ID'
    },
    {
        key: 'type',
        title: 'Type'
    },
    {
        key: 'facts',
        title: 'Facts',
        render: (row: any) => {
            const factContent: any[] = []
            factContent.push(h('li', h('span', [`UUID: ${row.uuid}`, h(ClipboardCheck, {size: 1, class: 'icons clickable iconInTooltip', onclick: () => copyToClipboard(row.uuid) })])))
            if (row.group) factContent.push(h('li', `group: ${row.group}`))
            if (row.publisher) factContent.push(h('li', `group: ${row.publisher}`))
            if (row.name) factContent.push(h('li', `name: ${row.name}`))
            if (row.identifiers && row.identifiers.length) row.identifiers.forEach((i: any) => factContent.push(h('li', [`${i.idType}: ${i.idValue}`, h(ClipboardCheck, {size: 1, class: 'icons clickable iconInTooltip', onclick: () => copyToClipboard(i.idValue) })])))
            row.tags.forEach((t: any) => factContent.push(h('li', `${t.key}: ${t.value}`)))
            if (row.softwareMetadata) {
                Object.keys(row.softwareMetadata).forEach(k => {
                    if (k !== 'digestRecords' && k !== 'downloadLinks' && row.softwareMetadata[k]) factContent.push(h('li', `${k}: ${row.softwareMetadata[k]}`))
                })
            }
            if (row.softwareMetadata.downloadLinks && row.softwareMetadata.downloadLinks.length) row.softwareMetadata.downloadLinks.forEach((d: any) => factContent.push(h('li', `download link: ${d.uri}`)))
            if (row.softwareMetadata.digestRecords && row.softwareMetadata.digestRecords.length) row.softwareMetadata.digestRecords.forEach((d: any) => factContent.push(h('li', `digest: ${d.algo} - ${d.digest}`)))
            if (row.notes && row.notes.length) factContent.push(h('li', `notes: ${row.notes}`))
            if (row.supportedCpuArchitectures && row.supportedCpuArchitectures.length) factContent.push(h('li', `Supported CPU Architectures: ${row.supportedCpuArchitectures.toString()}`))
            if (row.supportedOs && row.supportedOs.length) factContent.push(h('li', `Supported OS: ${row.supportedOs.toString()}`))
            
            const els: any[] = [
                h(NTooltip, {
                    trigger: 'hover',
                    contentStyle: 'max-width: 900px; white-space: normal; word-break: break-word;'
                }, {trigger: () => h(NIcon,
                    {
                        class: 'icons',
                        size: 25,
                    }, () => h(Info20Regular)),
                default: () =>  h('ul', factContent)
                }
                )
            ]
            // If this is a container and SHA_256 digest is present, add a copy icon to copy
            // displayIdentifier@sha256:<digest>
            if (row.type === 'CONTAINER' && row.softwareMetadata && row.softwareMetadata.digestRecords && row.softwareMetadata.digestRecords.length) {
                const sha256 = row.softwareMetadata.digestRecords.find((d: any) => d.algo === 'SHA_256')
                if (sha256 && row.displayIdentifier) {
                    const copyRefEl = h(NIcon,
                        {
                            title: 'Copy container image reference with digest)',
                            class: 'icons clickable',
                            size: 25,
                            onClick: () => copyToClipboard(`${row.displayIdentifier}@sha256:${sha256.digest}`)
                        }, () => h(ClipboardCheck))
                    els.push(copyRefEl)
                }
            }
            return h('div', els)
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            let els: any[] = []
            
            const addArtifactEl = h(NIcon,
                {
                    title: 'Add Artifact',
                    class: 'icons clickable',
                    size: 25,
                    onClick: () => { 
                        deliverableAddArtifactSceId.value = row.uuid
                        showDeliverableAddArtifactModal.value = true
                    
                    }
                }, () => h(BoxArrowUp20Regular))
            els.push(addArtifactEl)
            if (!els.length) els.push(h('span', 'N/A'))
            return h('div', els)
        }
    }
]

// Group the flat inProducts release list into the 3-level
// (component → branch → releases) shape that ComponentBranchesTable
// renders — same display the "Releases for day" widget uses, so the two
// surfaces stay consistent. Releases without resolved componentDetails
// or branchDetails are dropped (no anchor for the table's hierarchy).
const partOfProductsComponentRows: ComputedRef<any[]> = computed((): any[] => {
    const list: any[] = inProductsList.value || []
    if (!list.length) return []
    const byComponent = new Map<string, any>()
    for (const rel of list) {
        const cd = rel?.componentDetails
        const bd = rel?.branchDetails
        if (!cd?.uuid || !bd?.uuid) continue
        let comp = byComponent.get(cd.uuid)
        if (!comp) {
            comp = {
                uuid: cd.uuid,
                name: cd.name,
                type: cd.type,
                versionSchema: cd.versionSchema,
                branches: new Map<string, any>()
            }
            byComponent.set(cd.uuid, comp)
        }
        let branch = comp.branches.get(bd.uuid)
        if (!branch) {
            branch = {
                uuid: bd.uuid,
                name: bd.name,
                status: bd.status,
                versionSchema: bd.versionSchema,
                // Branch type (vs BranchWithReleases) doesn't expose
                // latestReleaseVersion; the Part of Products tab doesn't enable
                // the "latest" column anyway. Leave undefined — table's
                // isLatest derivation safely defaults to false.
                latestReleaseVersion: undefined,
                releases: []
            }
            comp.branches.set(bd.uuid, branch)
        }
        branch.releases.push({
            uuid: rel.uuid,
            version: rel.version,
            createdDate: rel.createdDate,
            lifecycle: rel.lifecycle,
            metrics: rel.metrics
        })
    }
    return Array.from(byComponent.values()).map(c => ({
        uuid: c.uuid,
        name: c.name,
        type: c.type,
        versionSchema: c.versionSchema,
        branches: Array.from(c.branches.values())
    }))
})

const parentReleaseTableFields: ComputedRef<DataTableColumns<any>> = computed((): DataTableColumns<any> => [
    {
        type: 'expand',
        expandable: (row: any) => row.releaseDetails && row.releaseDetails.componentDetails ? row.releaseDetails.componentDetails.type === 'PRODUCT' && row.releaseDetails.parentReleases : false,
        renderExpand: (row: any) => {
            if (row.releaseDetails && row.releaseDetails.componentDetails) {
                return h(NDataTable, {
                    data: row.releaseDetails.parentReleases,
                    columns: parentReleaseTableFields.value
                })
            }
        }
    },
    {
        key: 'component',
        title: 'Component / Product',
        render(row: any) {
            if (row.releaseDetails && row.releaseDetails.componentDetails) {
                const routeName = row.releaseDetails.componentDetails.type === 'COMPONENT' ? 'ComponentsOfOrg' : 'ProductsOfOrg'
                return h(RouterLink, 
                    {to: {name: routeName,
                        params: {orguuid: release.value.org, compuuid: row.releaseDetails.componentDetails.uuid}},
                    style: "text-decoration: none;"},
                    () => row.releaseDetails.componentDetails.name )
            }
        }
    },
    {
        key: 'branch',
        title: 'Branch / ' + (words.value.branchFirstUpper || 'Feature Set'),
        render(row: any) {
            if (row.releaseDetails && row.releaseDetails.componentDetails) {
                const routeName = row.releaseDetails.componentDetails.type === 'COMPONENT' ? 'ComponentsOfOrg' : 'ProductsOfOrg'
                return h(RouterLink, 
                    {to: {name: routeName,
                        params: {orguuid: release.value.org, compuuid: row.releaseDetails.componentDetails.uuid,
                            branchuuid: row.releaseDetails.branchDetails.uuid
                        }},
                    style: "text-decoration: none;"},
                    () => row.releaseDetails.branchDetails.name )
            }
        }
    },
    {
        key: 'version',
        title: 'Version',
        render(row: any) {
            if (row.releaseDetails && row.releaseDetails.componentDetails) {
                return h(RouterLink, 
                    {to: {name: 'ReleaseView', params: {uuid: row.release}},
                        style: "text-decoration: none;"},
                    () => row.releaseDetails.version )
            }
        }
    },
    {
        key: 'lifecycle',
        title: 'Lifecycle',
        render(row: any) {
            if (row.releaseDetails && row.releaseDetails.componentDetails) {
                return h('span', resolveLifecycleLabel(row.releaseDetails.lifecycle) )
            }
        }
    },
    {
        key: 'vulnerabilities',
        title: 'Vulnerabilities',
        render: (row: any) => {
            const child = row?.releaseDetails
            if (!child) return [h('div'), 'N/A']
            const status = getReleaseScanStatus(child, dtrackConfigured.value, dtrackKeyState.value, bearHold.value)
            if (status.kind === 'not-applicable') return []
            if (status.kind !== 'ready') return [renderChildScanStatusBadge(status)]
            let els: any[] = []
            if (child.metrics) {
                const criticalEl = h('div', {title: 'Criticial Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.CRITICAL}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, 'CRITICAL', ['Vulnerability', 'Weakness'])}, child.metrics.critical)
                const highEl = h('div', {title: 'High Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.HIGH}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, 'HIGH', ['Vulnerability', 'Weakness'])}, child.metrics.high)
                const medEl = h('div', {title: 'Medium Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.MEDIUM}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, 'MEDIUM', ['Vulnerability', 'Weakness'])}, child.metrics.medium)
                const lowEl = h('div', {title: 'Low Severity Vulnerabilities', class: 'circle', style: `background: ${constants.VulnerabilityColors.LOW}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, 'LOW', ['Vulnerability', 'Weakness'])}, child.metrics.low)
                const unassignedEl = h('div', {title: 'Vulnerabilities with Unassigned Severity', class: 'circle', style: `background: ${constants.VulnerabilityColors.UNASSIGNED}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, 'UNASSIGNED', ['Vulnerability', 'Weakness'])}, child.metrics.unassigned)
                els = [h(NSpace, {size: 1}, () => [criticalEl, highEl, medEl, lowEl, unassignedEl])]
            }
            if (!els.length) els = [h('div'), 'N/A']
            return els
        }
    },
    {
        key: 'violations',
        title: 'Violations',
        render: (row: any) => {
            const child = row?.releaseDetails
            if (!child) return [h('div'), 'N/A']
            const status = getReleaseScanStatus(child, dtrackConfigured.value, dtrackKeyState.value, bearHold.value)
            if (status.kind === 'not-applicable') return []
            if (status.kind !== 'ready') return [renderChildScanStatusBadge(status)]
            let els: any[] = []
            if (child.metrics) {
                const licenseEl = h('div', {title: 'Licensing Policy Violations', class: 'circle', style: `background: ${constants.ViolationColors.LICENSE}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, '', 'Violation')}, child.metrics.policyViolationsLicenseTotal)
                const securityEl = h('div', {title: 'Security Policy Violations', class: 'circle', style: `background: ${constants.ViolationColors.SECURITY}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, '', 'Violation')}, child.metrics.policyViolationsSecurityTotal)
                const operationalEl = h('div', {title: 'Operational Policy Violations', class: 'circle', style: `background: ${constants.ViolationColors.OPERATIONAL}; cursor: pointer;`, onClick: () => viewDetailedVulnerabilitiesForRelease(row.release, '', 'Violation')}, child.metrics.policyViolationsOperationalTotal)
                els = [h(NSpace, {size: 1}, () => [licenseEl, securityEl, operationalEl])]
            }
            if (!els.length) els = [h('div'), 'N/A']
            return els
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            let els: any[] = []
            if (row.releaseDetails && row.releaseDetails.componentDetails && isWritable.value && isUpdatable.value) {
                const deleteEl = h(NIcon, {
                    title: 'Delete Component',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => {
                        deleteComponentRelease(row.release)
                    }
                }, 
                { 
                    default: () => h(Trash) 
                }
                )
                els.push(deleteEl)
            }
            if (!els.length) els = [h('div'), 'N/A']
            return els
        }
    }
])

/**
 * Is anybody accountable for this commit, and can the reader do something about it.
 *
 * <p>Recognition is signed by an enrolled key, attributed to a live agent session, or claimed in
 * an attestation -- the three ways somebody can be held to a commit. Unrecognized is the state
 * locks and integrity rules are written about, so the badge offers the one action that resolves
 * it rather than making the reader go and find it.
 */
/** "claimed by Ada" rather than "claimed": the point of a claim is which person it names. */
function claimantOf (row: any): string {
    const att = row.attestation
    if (!att) return ''
    return att.actorName || (att.actorType === 'AGENT' ? 'an agent' : att.actor ? 'a user' : '')
}

/** Every principal's standing statement, newest first, for the tooltip and the modal. */
function standingClaims (row: any): any[] {
    return (row?.attestation?.claims || []).filter((c: any) => !!c)
}

function claimLine (c: any): string {
    const who = c.actorName || (c.actorType === 'AGENT' ? 'an agent' : 'a user')
    const when = c.createdDate ? new Date(c.createdDate).toLocaleString('en-CA') : ''
    const verb = c.verdict === 'MINE' ? 'claims it' : 'disowns it'
    return `${who} ${verb}${when ? ' · ' + when : ''}${c.note ? ' — ' + c.note : ''}`
}

function renderRecognitionBadge (row: any) {
    const claim = row.attestation?.state
    const who = claimantOf(row)
    if (row.recognized) {
        const how = claim === 'MINE' ? (who ? `claimed by ${who}` : 'claimed') : 'recognized'
        const when = row.attestation?.claimedAt
            ? new Date(row.attestation.claimedAt).toLocaleString('en-CA') : ''
        return h(NTooltip, { style: 'max-width: 380px;' }, {
            trigger: () => h(NTag, { size: 'tiny', type: 'success', bordered: false }, { default: () => how }),
            default: () => [
                h('div', row.attestation?.detail
                    || 'Somebody can be held to this commit: an enrolled key signed it, an agent session owns it, or it has been claimed.'),
                when ? h('div', { style: 'margin-top: 4px;' }, `claimed ${when}`) : null,
            ].filter(Boolean),
        })
    }
    const claims = standingClaims(row)
    const children: any[] = [
        h(NTooltip, { style: 'max-width: 420px;' }, {
            trigger: () => h(NTag, {
                size: 'tiny',
                type: claim === 'CONFLICT' || claim === 'NOT_MINE' ? 'error' : 'warning',
                bordered: false
            }, { default: () => claim === 'NOT_MINE' ? 'disowned' : claim === 'CONFLICT' ? 'contested' : 'unclaimed' }),
            // A contested commit that says only "contested" tells the reader nothing they can act
            // on. Who says what, with their notes, is the whole content of the disagreement.
            default: () => [
                h('div', claim === 'CONFLICT'
                    ? 'Two principals each say this commit is theirs. One of them has to withdraw.'
                    : (row.attestation?.detail
                        || 'Nobody is accountable for this commit: it is unsigned, unattributed and unclaimed.')),
                ...claims.map((c: any) => h('div', { style: 'margin-top: 4px;' }, claimLine(c))),
            ],
        })
    ]
    if (isWritable.value && row.uuid) {
        children.push(h(NButton, {
            size: 'tiny', quaternary: true, style: 'margin-left: 4px;',
            onClick: () => openCommitClaim(row)
        }, { default: () => claim === 'CONFLICT' ? 'resolve' : 'claim' }))
    }
    return h('div', { style: 'display: flex; align-items: center;' }, children)
}

const commitClaimModalOpen = ref(false)
const commitClaimSubject = ref<any>(null)
const commitClaimDraft = reactive({ verdict: 'MINE', note: '' })

const commitClaimClaims: ComputedRef<any[]> = computed((): any[] =>
    (commitClaimSubject.value?.attestation?.claims || []).filter((c: any) => !!c))

/**
 * Withdraw one standing statement. This is what resolves a contested commit: the claim that
 * should not have been made is revoked, the log keeps it, and recognition is recomputed from
 * what still stands.
 */
async function withdrawClaim (claim: any) {
    try {
        await store.dispatch('revokeAttestation', {
            uuid: claim.uuid,
            reason: 'withdrawn from the release page'
        })
        notify('success', 'Withdrawn', 'The statement is revoked and kept on the record.')
        commitClaimModalOpen.value = false
        await fetchRelease()
    } catch (error: any) {
        notify('error', 'Error', commonFunctions.extractGraphQLErrorMessage(error))
    }
}

function openCommitClaim (row: any) {
    commitClaimSubject.value = row
    commitClaimDraft.verdict = 'MINE'
    commitClaimDraft.note = ''
    commitClaimModalOpen.value = true
}

async function submitCommitClaim () {
    try {
        await store.dispatch('attest', {
            subjectType: 'SCE',
            subjectUuid: commitClaimSubject.value.uuid,
            verdict: commitClaimDraft.verdict,
            note: commitClaimDraft.note
        })
        notify('success', 'Recorded',
            commitClaimDraft.verdict === 'MINE'
                ? 'The commit is now accountable. Any lock waiting only on it can be released.'
                : 'Recorded as disowned. Locks waiting on it now need an admin.')
        commitClaimModalOpen.value = false
        await fetchRelease()
    } catch (error: any) {
        notify('error', 'Error', commonFunctions.extractGraphQLErrorMessage(error))
    }
}

/**
 * Render the SourceCodeEntry.signature verdict as a small NTag with a
 * tooltip carrying the format / owner / fingerprint / verifiedAt details.
 * Mirrors the AiAgentSessionView Commits-tab badge so the two pages
 * read the same way.
 */
function renderSignatureBadge (sig: any) {
    if (!sig || !sig.state || sig.state === 'UNSIGNED') {
        return h(NTag, { size: 'tiny', type: 'default' }, { default: () => 'unsigned' })
    }
    const state = sig.state as string
    const tone: 'success' | 'warning' | 'error' | 'default' =
        state === 'VERIFIED' ? 'success'
            : state === 'INVALID_SIGNATURE' || state === 'WRONG_SIGNER' || state === 'ERRORED' ? 'error'
                : state === 'UNKNOWN_KEY' || state === 'KEY_REVOKED' ? 'warning'
                    : 'default'
    const tip = [
        sig.format ? `format: ${sig.format}` : '',
        sig.signedByOwnerType ? `owner: ${sig.signedByOwnerType}` : '',
        sig.keyFingerprint ? `fp: ${sig.keyFingerprint}` : '',
        sig.verifiedAt ? `verified: ${new Date(sig.verifiedAt).toLocaleString('en-CA')}` : '',
    ].filter(Boolean).join(' · ')
    return h(NTooltip, {}, {
        trigger: () => h(NTag, { size: 'tiny', type: tone, bordered: false }, { default: () => state }),
        default: () => tip || state,
    })
}

/**
 * Render the Author column with inline attribution chips.
 * - Top line: commit author name + email (verbatim from the commit object).
 * - Below: small chips that link to the authoring agent / agentic session /
 *   verified-signer committer when present. Agent + session uuids come from
 *   the commit-trailer parser; committer is the resolved owner of a
 *   VERIFIED signature with signedByOwnerType=COMMITTER.
 */
function renderAuthorWithAttribution (row: any) {
    const children: any[] = []
    const authorLine: any[] = []
    if (row.commitAuthor) authorLine.push(row.commitAuthor)
    if (row.commitEmail) authorLine.push(authorLine.length ? `, ${row.commitEmail}` : row.commitEmail)
    if (authorLine.length) children.push(h('div', authorLine.join('')))
    const chips: any[] = []
    if (row.agent) {
        chips.push(h(RouterLink, {
            to: { name: 'AiAgentView', params: { uuid: row.agent } },
            class: 'attrib-chip attrib-chip--agent',
        }, () => `agent ${String(row.agent).slice(0, 8)}…`))
    }
    if (row.agentSession) {
        chips.push(h(RouterLink, {
            to: { name: 'AiAgentSessionView', params: { uuid: row.agentSession } },
            class: 'attrib-chip attrib-chip--session',
        }, () => `session ${String(row.agentSession).slice(0, 8)}…`))
    }
    if (row.signature?.signedByOwnerType === 'COMMITTER' && row.signature?.signedByOwnerUuid) {
        chips.push(h(RouterLink, {
            to: { name: 'CommitterView', params: { uuid: row.signature.signedByOwnerUuid } },
            class: 'attrib-chip attrib-chip--committer',
        }, () => `committer ${String(row.signature.signedByOwnerUuid).slice(0, 8)}…`))
    } else if (row.signature?.signedByOwnerType === 'AGENT' && row.signature?.signedByOwnerUuid
            && !row.agent) {
        // VERIFIED by an AGENT key but no trailer-attributed agent on SCE —
        // fall back to the verifier's resolved owner so the link is still
        // discoverable.
        chips.push(h(RouterLink, {
            to: { name: 'AiAgentView', params: { uuid: row.signature.signedByOwnerUuid } },
            class: 'attrib-chip attrib-chip--agent',
        }, () => `agent ${String(row.signature.signedByOwnerUuid).slice(0, 8)}…`))
    }
    if (chips.length) children.push(h('div', { class: 'attrib-row' }, chips))
    return h('div', children)
}

const pullRequestsTableFields: DataTableColumns<any> = [
    {
        key: 'identity',
        title: 'PR',
        width: 80,
        render: (row: any) => h(RouterLink, {
            to: { name: 'PullRequestView', params: { uuid: row.uuid } },
            class: 'pr-link',
        }, () => `#${row.identity ?? row.uuid.slice(0, 8)}`),
    },
    {
        key: 'title',
        title: 'Title',
        render: (row: any) => row.title || h('span', { class: 'dim' }, '—'),
    },
    {
        key: 'state',
        title: 'State',
        width: 110,
        render: (row: any) => {
            const s = (row.state || 'OPEN').toUpperCase()
            const type = s === 'MERGED' ? 'success' : s === 'CLOSED' ? 'default' : 'info'
            return h(NTag, { size: 'small', type, round: true }, () => s)
        },
    },
    {
        key: 'branches',
        title: 'Branches',
        render: (row: any) => {
            const src = row.sourceBranchName || ''
            const tgt = row.targetBranchName || ''
            if (!src && !tgt) return h('span', { class: 'dim' }, '—')
            return h('code', { class: 'pr-branches' }, `${src} → ${tgt}`)
        },
    },
    {
        key: 'endpoint',
        title: '',
        width: 50,
        render: (row: any) => row.endpoint ? h('a', { href: row.endpoint, target: '_blank' }, '↗') : null,
    },
]

const commitTableFields: DataTableColumns<any> = [
    {
        key: 'date',
        title: 'Date',
        render: (row: any) => {
            if (row.dateActual) return (new Date(row.dateActual)).toLocaleString('en-CA')
        }
    },
    {
        key: 'signature',
        title: 'Signature',
        width: 130,
        render: (row: any) => renderSignatureBadge(row.signature),
    },
    {
        key: 'recognized',
        title: 'Accountable',
        width: 150,
        render: (row: any) => renderRecognitionBadge(row),
    },
    {
        key: 'commitMessage',
        title: 'Message'
    },
    {
        key: 'author',
        title: 'Author',
        render: (row: any) => renderAuthorWithAttribution(row),
    },
    {
        key: 'facts',
        title: 'Facts',
        minWidth: 60,
        render: (row: any) => {
            const factContent: any[] = []
            factContent.push(h('li', h('span', [`UUID: ${row.uuid}`, h(ClipboardCheck, {size: 1, class: 'icons clickable iconInTooltip', onclick: () => copyToClipboard(row.uuid) })])))
            factContent.push(h('li', `Commit Hash: ${row.commit}`))
            factContent.push(h('li', `Branch: ${updatedRelease.value.sourceCodeEntryDetails.vcsBranch}`))
            if (updatedRelease.value.sourceCodeEntryDetails.vcsRepository?.uri) factContent.push(h('li', `VCS Repo URI: ${updatedRelease.value.sourceCodeEntryDetails.vcsRepository?.uri}`))
            const els: any[] = [
                h(NTooltip, {
                    trigger: 'hover',
                    contentStyle: 'max-width: 900px; white-space: normal; word-break: break-word;'
                }, {trigger: () => h(NIcon,
                    {
                        class: 'icons',
                        size: 25,
                    }, () => h(Info20Regular)),
                default: () =>  h('ul', factContent)
                }
                )
            ]
            return h('div', els)
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 90,
        render: (row: any) => {
            let els: any[] = []
            if (updatedRelease.value.sourceCodeEntryDetails.vcsRepository?.uri) {
                const link = linkifyCommit(updatedRelease.value.sourceCodeEntryDetails.vcsRepository?.uri, row.commit)
                if (link) {
                    const openCommitIcon = h(NIcon,
                        {
                            title: 'Open Commit in New Window',
                            class: 'icons clickable',
                            size: 25
                        }, () => h(Link))
                    const ocEl = h('a', {target: '_blank', href: link}, openCommitIcon)
                    els.push(ocEl)
                }
            }
            const addArtifactEl = h(NIcon,
                {
                    title: 'Add Artifact',
                    class: 'icons clickable',
                    size: 25,
                    onClick: () => {
                        sceAddArtifactSceId.value = row.uuid
                        showSCEAddArtifactModal.value = true

                    }
                }, () => h(BoxArrowUp20Regular))
            els.push(addArtifactEl)
            if (!els.length) els.push(h('span', 'N/A'))
            return h('div', { style: 'display: flex; gap: 6px; align-items: center;' }, els)
        }
    }
]

const failedReleaseCommitTableFields: DataTableColumns<any> = [
    {
        key: 'release',
        title: 'Release',
        render: (row: any) => {
            const els: any[] = [row.releaseVersion]
            if (row.releaseLifecycle === 'REJECTED') {
                els.push(h(NTag, { type: 'error', size: 'small', style: 'margin-left: 8px;' }, () => 'REJECTED'))
            } else if (row.releaseLifecycle === 'PENDING') {
                els.push(h(NTag, { type: 'warning', size: 'small', style: 'margin-left: 8px;' }, () => 'PENDING'))
            } else if (row.releaseLifecycle === 'CANCELLED') {
                els.push(h(NTag, { type: 'warning', size: 'small', style: 'margin-left: 8px;' }, () => 'CANCELLED'))
            }
            return h('span', els)
        }
    },
    {
        key: 'date',
        title: 'Date',
        render: (row: any) => {
            if (row.dateActual) return (new Date(row.dateActual)).toLocaleString('en-CA')
        }
    },
    {
        key: 'signature',
        title: 'Signature',
        width: 130,
        render: (row: any) => renderSignatureBadge(row.signature),
    },
    {
        key: 'recognized',
        title: 'Accountable',
        width: 150,
        render: (row: any) => renderRecognitionBadge(row),
    },
    {
        key: 'commitMessage',
        title: 'Message'
    },
    {
        key: 'author',
        title: 'Author',
        render: (row: any) => renderAuthorWithAttribution(row),
    },
    {
        key: 'facts',
        title: 'Facts',
        minWidth: 60,
        render: (row: any) => {
            const factContent: any[] = []
            factContent.push(h('li', h('span', [`UUID: ${row.uuid}`, h(ClipboardCheck, {size: 1, class: 'icons clickable iconInTooltip', onclick: () => copyToClipboard(row.uuid) })])))
            factContent.push(h('li', `Commit Hash: ${row.commit}`))
            factContent.push(h('li', `Branch: ${updatedRelease.value.sourceCodeEntryDetails?.vcsBranch || ''}`))
            if (updatedRelease.value.sourceCodeEntryDetails?.vcsRepository?.uri) factContent.push(h('li', `VCS Repo URI: ${updatedRelease.value.sourceCodeEntryDetails.vcsRepository.uri}`))
            const els: any[] = [
                h(NTooltip, {
                    trigger: 'hover',
                    contentStyle: 'max-width: 900px; white-space: normal; word-break: break-word;'
                }, {trigger: () => h(NIcon,
                    {
                        class: 'icons',
                        size: 25,
                    }, () => h(Info20Regular)),
                default: () =>  h('ul', factContent)
                }
                )
            ]
            return h('div', els)
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 90,
        render: (row: any) => {
            let els: any[] = []
            if (updatedRelease.value.sourceCodeEntryDetails?.vcsRepository?.uri) {
                const link = linkifyCommit(updatedRelease.value.sourceCodeEntryDetails.vcsRepository.uri, row.commit)
                if (link) {
                    const openCommitIcon = h(NIcon,
                        {
                            title: 'Open Commit in New Window',
                            class: 'icons clickable',
                            size: 25
                        }, () => h(Link))
                    const ocEl = h('a', {target: '_blank', href: link}, openCommitIcon)
                    els.push(ocEl)
                }
            }
            if (!els.length) els.push(h('span', 'N/A'))
            return h('div', { style: 'display: flex; gap: 6px; align-items: center;' }, els)
        }
    }
]

const changelogTableFields: DataTableColumns<any> = [
    {
        key: 'oldPurl',
        title: 'Old Purl',
        sorter: (a: any, b: any) => (a.oldPurl || '').localeCompare(b.oldPurl || ''),
        render: (row: any) => {
            return row.oldPurl || ''
        }
    },
    {
        key: 'newPurl',
        title: 'New Purl',
        sorter: (a: any, b: any) => (a.newPurl || '').localeCompare(b.newPurl || ''),
        render: (row: any) => {
            const purlText = row.newPurl || ''
            if (!purlText || !purlText.startsWith('pkg:')) return purlText
            return h('a', {
                href: '#',
                style: 'color: #337ab7; cursor: pointer; text-decoration: underline;',
                title: 'Open dependency graph for this purl in this release',
                onClick: (e: Event) => {
                    e.preventDefault()
                    openSbomComponentGraphByPurl(purlText)
                }
            }, purlText)
        }
    },
    {
        key: 'changeType',
        title: 'Change Type',
        width: 150,
        sorter: (a: any, b: any) => a.changeType.localeCompare(b.changeType),
        render: (row: any) => {
            return row.changeType
        }
    }
]

function purlBaseName(purl: string): string | null {
    try {
        const parsed = PackageURL.fromString(purl)
        // Reconstruct without version: type + namespace + name
        return new PackageURL(parsed.type, parsed.namespace, parsed.name, null, null, null).toString()
    } catch {
        return null
    }
}

function mergeUpdatedComponents(addedItems: any[], removedItems: any[]): any[] {
    const mergedData: any[] = []
    const usedAddedIndices = new Set<number>()
    const usedRemovedIndices = new Set<number>()
    
    // Compare each added item with each removed item
    addedItems.forEach((addedItem, addedIndex) => {
        if (usedAddedIndices.has(addedIndex)) return
        
        const addedPurl = addedItem.purl || 'PURL unknown'
        const addedBaseName = purlBaseName(addedPurl)
        if (!addedBaseName) return
        
        removedItems.forEach((removedItem, removedIndex) => {
            if (usedRemovedIndices.has(removedIndex)) return
            
            const removedPurl = removedItem.purl || 'PURL unknown'
            const removedBaseName = purlBaseName(removedPurl)
            if (!removedBaseName) return
            
            // If base names match, merge into an "Updated" entry
            if (addedBaseName === removedBaseName) {
                mergedData.push({
                    ...addedItem,
                    changeType: 'Updated',
                    oldPurl: removedPurl,
                    newPurl: addedPurl
                })
                
                // Mark both items as used
                usedAddedIndices.add(addedIndex)
                usedRemovedIndices.add(removedIndex)
            }
        })
    })
    
    // Add remaining unmerged added items
    addedItems.forEach((item, index) => {
        if (!usedAddedIndices.has(index)) {
            mergedData.push({
                ...item,
                changeType: 'Added',
                oldPurl: '',
                newPurl: item.purl || 'PURL unknown'
            })
        }
    })
    
    // Add remaining unmerged removed items
    removedItems.forEach((item, index) => {
        if (!usedRemovedIndices.has(index)) {
            mergedData.push({
                ...item,
                changeType: 'Removed',
                oldPurl: item.purl || 'PURL unknown',
                newPurl: ''
            })
        }
    })
    
    return mergedData
}

const combinedChangelogData: ComputedRef<any[]> = computed((): any[] => {
    if (!release.value?.releaseCollection?.artifactComparison?.changelog) {
        return []
    }
    
    const addedItems = release.value.releaseCollection.artifactComparison.changelog.added || []
    const removedItems = release.value.releaseCollection.artifactComparison.changelog.removed || []
    
    return mergeUpdatedComponents(addedItems, removedItems)
})

function changelogRowKey(row: any) {
    return `${row.changeType}-${row.purl}`
}

async function triggerEnrichment (artifact: string) {
    try {
        const resp = await graphqlClient.mutate({
            mutation: gql`
                mutation triggerEnrichment($artifact: ID!) {
                    triggerEnrichment(artifact: $artifact) {
                        triggered
                        message
                        bomUuid
                    }
                }
            `,
            variables: { artifact },
            fetchPolicy: 'no-cache'
        })
        const result = resp.data?.triggerEnrichment
        if (result) {
            const message = [
                `Triggered: ${result.triggered ? 'true' : 'false'}`,
                result.message ? `Message: ${result.message}` : null,
                result.bomUuid ? `BOM UUID: ${result.bomUuid}` : null
            ].filter(Boolean).join(' | ')
            notify(result.triggered ? 'success' : 'error', 'Enrichment Trigger', message)
        } else {
            notify('error', 'Enrichment Trigger Failed', 'No response received from enrichment trigger.')
        }
    } catch (e: any) {
        notify('error', 'Enrichment Trigger Failed', e.message)
    }
}

async function fetchProductArtifacts () {
    if (productArtifactsLoaded.value || productArtifactsLoading.value) return
    productArtifactsLoading.value = true
    try {
        const rlzFetchObj: any = { release: releaseUuid.value }
        if (props.orgprop) {
            rlzFetchObj.org = props.orgprop
        }
        const underlying = await store.dispatch('fetchUnderlyingArtifacts', rlzFetchObj)
        underlyingParentReleases.value = underlying?.parentReleases ?? []
        productArtifactsLoaded.value = true
    } catch (e: any) {
        console.error('Failed to fetch product artifact details:', e)
        notify('error', 'Error', 'Failed to load artifact details.')
    } finally {
        productArtifactsLoading.value = false
    }
}

async function fetchInProducts () {
    if (inProductsLoaded.value || inProductsLoading.value) return
    inProductsLoading.value = true
    try {
        const rlzFetchObj: any = { release: releaseUuid.value }
        if (props.orgprop) rlzFetchObj.org = props.orgprop
        inProductsList.value = await store.dispatch('fetchReleaseInProducts', rlzFetchObj)
        inProductsLoaded.value = true
    } catch (e: any) {
        console.error('Failed to fetch inProducts:', e)
        notify('error', 'Error', 'Failed to load products that ship this release.')
    } finally {
        inProductsLoading.value = false
    }
}

async function handleTabSwitch(tabName: string) {
    if (tabName === "compare") {
        await fetchReleases()
    } else if (tabName === "history") {
        await Promise.all([loadUsers(), loadOrgKeys(), loadAcollections()])
    } else if (tabName === "underlyingArtifacts" && isProductRelease.value) {
        await fetchProductArtifacts()
    } else if (tabName === "bomComponents") {
        handleBomSubTabSwitch(bomSubTab.value)
    } else if (tabName === "partOfProducts") {
        await fetchInProducts()
    } else if (tabName === "support") {
        // The gauge is release-scoped and is otherwise only fetched when the SBOM list loads,
        // so a Support tab opened first would render an empty alert forever. Loading it here
        // as well keeps the two copies of the gauge showing the same number whichever tab the
        // operator reached first.
        await loadSbomCoverage()
    }
}

</script>
    
<style scoped lang="scss">
// FDAW-170: the bulk modal footer; gap 8px 12px is n-space's medium gap (naive-ui 2.45.3), so the spacing is unchanged.
.bulk-modal-footer {
    display: flex;
    justify-content: flex-end;
    flex-wrap: wrap;
    gap: 8px 12px;
}
// The round page's task, board and verdict keep apart (RD2-24 run 1, T-1): ml-2 was defined nowhere.
.round-gap { margin-left: 8px; }
.riskPill {
    display: inline-flex;
    align-items: center;
    height: 1.8em;
    padding: 0 0.6em;
    margin-left: 4px;
    border-radius: 0.9em;
    color: #fff;
    white-space: nowrap;
    cursor: pointer;
}
// Legend swatches mirror the segmented control in the table so the
// legend teaches the same visual language the cells use.
.approval-legend-swatch {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 22px;
    height: 18px;
    border-radius: 3px;
    color: #fff;
    vertical-align: -4px;
    &--approve { background: #18a058; border: 1px solid #0f7a42; }
    &--reject { background: #d03050; border: 1px solid #a82741; }
}

.row {
    padding-left: 0.5%;
    font-size: 16px;
}

:deep(.attrib-row) {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    margin-top: 2px;
}

:deep(.attrib-chip) {
    font-family: monospace;
    font-size: 10px;
    padding: 1px 6px;
    border-radius: 4px;
    background: var(--n-color-embedded, #f5f5f5);
    color: var(--n-text-color-2, #555);
    text-decoration: none;
}
:deep(.attrib-chip:hover) {
    background: #e0e7ff;
}
:deep(.attrib-chip--agent) { color: #1e3a8a; }
:deep(.attrib-chip--session) { color: #14532d; }
:deep(.attrib-chip--committer) { color: #7c2d12; }

.release-view {
    position: relative;
}

.release-loading-overlay {
    position: absolute;
    inset: 0;
    min-height: 60vh;
    display: flex;
    align-items: center;
    justify-content: center;
    z-index: 2;
}

.container{
    margin-top: 1%;
    margin-right: 2%;
    margin-bottom: 1%;
}
.red {
    color: red;
}

.alert {
    display: inline-block;
}

.inline {
    display: inline;
}

.releaseElInList {
    display: inline-block;
}

.addIcon {
    margin-left: 5px;
}

.removeFloat {
    clear: both;
}

.textBox {
    width: fit-content;
    margin-bottom: 10px;
}

.historyList {
    display: grid;
    grid-template-columns: 75px 200px repeat(2, 0.5fr) 1.2fr;

    div {
        border-style: solid;
        border-width: thin;
        border-color: #edf2f3;
        padding-left: 2px;
    }
}

.historyList:hover {
    background-color: #d9eef3;
}

.historyHeader {
    background-color: #f9dddd;
    font-weight: bold;
}

</style>

<style lang="scss">
/* Dependency tree (Dependency-Track style horizontal layout).
   Intentionally NOT scoped: the tree is rendered via h() render functions, and
   Vue's scoped CSS only injects data-v-* attributes into elements that come
   from <template>, so scoped rules never match render-function output.
   Keeping selectors prefixed with .sbom-tree- to avoid global pollution. */
.sbom-tree-container {
    overflow: auto;
    padding: 8px 0;
    max-height: 70vh;
    border: 1px solid var(--n-border-color, rgba(255, 255, 255, 0.12));
    border-radius: 4px;
}

.sbom-tree-root {
    display: inline-block;
    padding: 8px 16px;
    min-width: 100%;
}

.sbom-tree-node {
    display: flex;
    align-items: center;
    flex-wrap: nowrap;
}

.sbom-tree-self {
    display: inline-flex;
    align-items: center;
    flex: 0 0 auto;
}

.sbom-tree-box {
    display: inline-block;
    padding: 3px 8px;
    border: 1px solid #4ea8c8;
    border-radius: 3px;
    background: transparent;
    color: inherit;
    font-family: monospace;
    font-size: 12px;
    white-space: nowrap;
    cursor: pointer;
}

.sbom-tree-box:hover {
    background: rgba(78, 168, 200, 0.12);
}

.sbom-tree-box.is-root {
    border-color: #f0a020;
    color: #f0a020;
}

.sbom-tree-box.is-cycle {
    border-style: dashed;
    border-color: #d03050;
    color: #d03050;
}

.sbom-tree-box.is-orphan {
    border-style: dashed;
    opacity: 0.7;
    cursor: default;
}

.sbom-tree-cycle-marker {
    margin-left: 6px;
    font-size: 11px;
}

.sbom-tree-expander {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 16px;
    height: 16px;
    margin: 0 4px;
    border: 1px solid #4ea8c8;
    border-radius: 50%;
    background: transparent;
    color: #4ea8c8;
    font-size: 12px;
    line-height: 1;
    cursor: pointer;
    padding: 0;
}

.sbom-tree-expander:hover:not(:disabled) {
    background: rgba(78, 168, 200, 0.18);
}

.sbom-tree-expander.is-leaf {
    visibility: hidden;
}

.sbom-tree-expander:disabled {
    cursor: default;
}

.sbom-tree-children {
    display: flex;
    flex-direction: column;
    margin-left: 4px;
}

.sbom-tree-item {
    position: relative;
    padding-left: 18px;
    padding-top: 3px;
    padding-bottom: 3px;
}

/* Horizontal arm at this item's center, drawn for every (non-root) item. */
.sbom-tree-item::before {
    content: '';
    position: absolute;
    top: 50%;
    left: 0;
    width: 14px;
    height: 0;
    border-top: 1px solid #4ea8c8;
}

/* Upward trunk segment — only drawn when there is a sibling ABOVE,
   i.e. this item is not the first child. Goes from the item's top down to its center,
   and (since border-top of this element is the trunk reaching the horizontal arm)
   we keep the horizontal arm via border-bottom. */
.sbom-tree-item:not(:first-child)::before {
    top: 0;
    height: 50%;
    border-top: none;
    border-left: 1px solid #4ea8c8;
    border-bottom: 1px solid #4ea8c8;
}

/* Downward trunk segment — only drawn when there is a sibling BELOW. */
.sbom-tree-item:not(:last-child)::after {
    content: '';
    position: absolute;
    top: 50%;
    left: 0;
    bottom: 0;
    border-left: 1px solid #4ea8c8;
}

.sbom-tree-item.is-root-item {
    padding-left: 0;
}

.sbom-tree-item.is-root-item::before,
.sbom-tree-item.is-root-item::after {
    display: none;
}

</style>