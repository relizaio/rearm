<template>
    <div class="componentOuterWrapper">
        <n-grid x-gap="8" cols="10 1:1 560:10"> <!-- FDAW-409: one column below 560 px of grid width, so the page tabs are not squeezed into 3 of 10. -->
            <!-- DevOps view (header View dropdown) swaps the two charts for the
                 "Deployed to" table; Security keeps the charts. -->
            <!-- A board's document series (task 36d0549e) shows no software charts; its panel sits below the
                 component's title (RD2-24 run 1, T-2). -->
            <n-gi v-if="!isDocument && myview === 'devops'" span="10">
                <deployed-to-widget
                    v-if="componentData?.uuid"
                    :org-uuid="myorg?.uuid || ''"
                    :component-uuid="componentData.uuid"
                    :component-type="componentData.type"
                    @open-release="openReleaseFromDeployedTo"
                />
            </n-gi>
            <n-gi v-else-if="!isDocument" span="10">
                <n-grid x-gap="12" cols="2">
                    <n-gi>
                        <releases-per-day-chart
                            :type="selectedBranchUuid ? 'BRANCH' : 'COMPONENT'"
                            :component-uuid="componentData?.uuid"
                            :branch-uuid="selectedBranchUuid || undefined"
                            :component-name="componentData?.name"
                            :component-type="componentData?.type"
                            :branch-name="selectedBranchUuid ? (branches.find((b: any) => b.uuid === selectedBranchUuid)?.name || '') : ''"
                            :org-uuid="myorg?.uuid"
                            :days-back="120"
                        />
                    </n-gi>
                    <n-gi>
                        <findings-over-time-chart
                            :type="selectedBranchUuid ? 'BRANCH' : 'COMPONENT'"
                            :component-uuid="componentData?.uuid"
                            :branch-uuid="selectedBranchUuid || undefined"
                            :component-name="componentData?.name"
                            :component-type="componentData?.type"
                            :branch-name="selectedBranchUuid ? (branches.find((b: any) => b.uuid === selectedBranchUuid)?.name || '') : ''"
                            :org-uuid="myorg?.uuid"
                            :days-back="120"
                        />
                    </n-gi>
                </n-grid>
            </n-gi>
            <n-gi :span="isDocument || wideTab ? 10 : 3">
                <div class="componentTop">
                    <div class="componentSummary">
                        <h5 v-if="componentData">
                            {{ words.componentFirstUpper }}: {{componentData.name}}
                            <n-tag
                                v-if="componentData?.effectiveLifecycle"
                                size="small"
                                round
                                :title="'Effective ' + words.componentFirstUpper + ' lifecycle (synthesised from releases)'"
                                :type="effectiveLifecycleTagType"
                                style="margin-left: 8px;"
                            >{{ effectiveLifecycleLabel }}</n-tag>
                        </h5>
                        <n-alert v-if="teaBanner" data-testid="tea-public-banner" type="error" :closable="false" style="margin: 4px 0;">
                            {{ teaBanner }}
                        </n-alert>
                        <upstream-ingested-marker v-if="upstreamMarkerAvailable && orguuid" subject="ITEM" :org-uuid="orguuid" :uuid="componentUuid"
                                                  :is-org-admin="upstreamMarkerOrgAdmin" />
                        <div class="componentIconsAndSettings">
                            <n-space v-cloak :size="0">
                                <n-icon v-if="componentData && componentData.type === 'COMPONENT' && isWritable && !isDocument" @click="genApiKey('rlz')" class="clickable icons" title="Generate Component API Key" size="24"><LockOpen /></n-icon>
                                <n-icon v-if="words.componentFirstUpper" class="clickable icons" :title="words.componentFirstUpper + ' Settings'" @click="openComponentSettings" size="24"><Tool /></n-icon>
                                <n-icon v-if="words.componentFirstUpper" class="clickable icons" :title="words.componentFirstUpper + ' Changelog'" @click="showComponentChangelogModal = true" size="24"><List /></n-icon>
                                <n-icon v-if="componentData" class="clickable icons" :title="'Feature Sets Including This ' + words.componentFirstUpper" @click="showFeatureSetParticipationModal = true" size="24"><Eye /></n-icon>
                                <n-icon v-if="componentData && componentData.type === 'COMPONENT' && componentData.vcs" class="clickable icons" title="Repository Properties" data-testid="repository-properties-icon" @click="openRepositoryPropertiesModal" size="24"><Tags /></n-icon>
                                <n-icon v-if="componentData && isWritable" class="clickable icons" title="Bulk-advance release lifecycles" @click="showBulkLifecycleModal = true" size="24"><Calendar /></n-icon>
                                <n-icon v-if="componentData" class="clickable icons" title="Export CLE document" @click="exportComponentCle" size="24"><Download /></n-icon>
                                <n-tooltip trigger="hover" v-if="componentData && componentData.uuid">
                                    <template #trigger>
                                        <n-icon class="icons" size="24"><InfoCircle /></n-icon>
                                    </template>
                                    <div>
                                        <strong>{{ words.componentFirstUpper }} UUID:</strong> {{ componentData.uuid }}
                                        <n-icon class="clickable icons" title="Copy UUID" @click="copyToClipboard(componentData.uuid)" size="24"><Clipboard /></n-icon>
                                    </div>
                                    <div v-if="updatedComponent && updatedComponent.vcsRepositoryDetails && updatedComponent.vcsRepositoryDetails.uri">
                                        <strong>VCS Repository:</strong> {{ updatedComponent.vcsRepositoryDetails.uri }}
                                        <n-icon class="clickable icons" title="Copy VCS Repository URI" @click="copyToClipboard(updatedComponent.vcsRepositoryDetails.uri, 'VCS repository')" size="24"><Clipboard /></n-icon>
                                        <a :href="'https://' + updatedComponent.vcsRepositoryDetails.uri" rel="noopener noreferrer"
                                        target="_blank"><n-icon class="clickable icons" title="Open VCS Repository URI in New Window" size="24"><ExternalLink /></n-icon></a>
                                    </div>
                                </n-tooltip>

                                <n-icon v-if="componentData && !isDocument" @click="navigateToVulnAnalysis" class="clickable icons" size="24" :title="'Open ' + words.componentFirstUpper + ' Finding Analysis'">
                                    <bug-outlined />
                                </n-icon>
                            </n-space>
                            <n-modal
                                v-model:show="showComponentChangelogModal"
                                preset="dialog"
                                :show-icon="false"
                                style="width: 90%"
                            >
                                <changelog-view
                                            :componentprop="componentData.uuid"
                                            :branchprop="selectedBranchUuid"
                                            :orgprop="componentData.org"
                                            :componenttypeprop="componentData.type"
                                            :iscomponentchangelog="true"
                                />
                            </n-modal>
                            <n-modal
                                v-model:show="showRepositoryPropertiesModal"
                                preset="dialog"
                                :show-icon="false"
                                title="Repository Properties"
                                style="width: 70%"
                            >
                                <p v-if="repositoryPropertiesError">{{ repositoryPropertiesError }}</p>
                                <template v-else-if="repositoryPropertiesLoaded">
                                    <p>Properties of repository {{ repositoryPropertiesName }}, shared by every component of the repository; read-only here.</p>
                                    <RepositoryPropertiesTable :properties="repositoryProperties" :can-clear="false" />
                                </template>
                            </n-modal>
                            <n-modal
                                v-model:show="showFeatureSetParticipationModal"
                                preset="dialog"
                                :show-icon="false"
                                style="width: 90%"
                            >
                                <feature-set-participation
                                    v-if="componentData"
                                    mode="component"
                                    :componentUuid="componentData.uuid"
                                    :componentName="componentData.name"
                                />
                            </n-modal>
                            <n-modal
                                v-model:show="showBulkLifecycleModal"
                                preset="dialog"
                                :show-icon="false"
                                style="max-width: 480px;"
                            >
                                <h2>Bulk-advance release lifecycles</h2>
                                <p style="margin-top: 8px;">
                                    Every release of this {{ words.component }} whose lifecycle is at or past
                                    <strong>Shipped</strong> but below the target will be bumped to the target.
                                    Pre-Shipped and terminal-state releases are not affected.
                                </p>
                                <p v-if="componentData?.effectiveLifecycle" style="margin-top: 4px;">
                                    Current effective lifecycle:
                                    <strong>{{ effectiveLifecycleLabel }}</strong>
                                </p>
                                <n-form-item label="Target lifecycle" style="margin-top: 16px;">
                                    <n-select
                                        v-model:value="bulkLifecycleTarget"
                                        :options="bulkLifecycleTargetOptions"
                                        placeholder="Select target lifecycle"
                                    />
                                </n-form-item>
                                <n-space justify="end" style="margin-top: 16px;">
                                    <n-button @click="showBulkLifecycleModal = false" :disabled="bulkLifecycleProcessing">Cancel</n-button>
                                    <n-button
                                        type="primary"
                                        :loading="bulkLifecycleProcessing"
                                        :disabled="!bulkLifecycleTarget"
                                        @click="runBulkLifecycle"
                                    >Apply</n-button>
                                </n-space>
                            </n-modal>
                            <n-modal
                                v-model:show="showAddBranchModal"
                                preset="dialog"
                                :show-icon="false"
                                style="width: 90%"
                            >
                                <h2>Create {{ words.branchFirstUpper }}</h2>
                                <n-form ref="createBranchForm" :model="createBranchObject" :rules="createBranchRules">
                                    <n-form-item label="Name" path="name">
                                        <n-input v-model:value="createBranchObject.name" required :placeholder="'Enter ' + words.branchFirstUpper + ' name'" />
                                    </n-form-item>
                                    <n-form-item label="Version Schema">
                                        <n-select
                                            v-model:value="createBranchObject.versionSchema"
                                            tag
                                            filterable
                                            :placeholder="'Select version schema for ' + words.branchFirstUpper"
                                            :options="constants.BranchVersionTypes" />
                                        <n-input
                                            v-if="createBranchObject.versionSchema === 'custom_version'"
                                            v-model:value="customBranchVersionSchema"
                                            placeholder="Custom Version Schema" />
                                    </n-form-item>
                                    <n-form-item>
                                        <n-button @click="onCreateBranchSubmit" type="success">
                                            Create
                                        </n-button>
                                        <n-button @click="onCreateBranchReset" type="warning">
                                            Reset
                                        </n-button>
                                    </n-form-item>
                                </n-form>
                            </n-modal>
                            <n-modal
                                v-model:show="showComponentSettingsModal"
                                preset="dialog"
                                :show-icon="false"
                                style="width: 90%; min-height: 95vh; background-color: white;" 
                                @update:show="handleComponentSettingsClose"
                            >
                                <h3>{{ words.componentFirstUpper }} Settings for {{ componentData?.name }}</h3>
                                <ComponentRevisionConflict v-if="revisionConflict" :conflict="revisionConflict.info" :users="users"
                                    :can-force="isWritable" :when="commonFunctions.dateDisplay" :component-word="words.component"
                                    @reload="reloadComponentForm" @force="forceSave" />
                                <n-tabs ref="settingsTabsRef"
                                    type="line" show-scroll-button
                                    size="medium"
                                    animated
                                    style="margin: 0 -4px"
                                    pane-style="padding-left: 4px; padding-right: 4px; box-sizing: border-box;"
                                    v-model:value="componentSettingsTab"
                                    @update:value="handleTabSwitch"
                                    v-tabs-a11y
                                >
                                    <n-tab-pane name="Core Settings">
                                        <div class="componentNameBlock" v-if="updatedComponent && componentData">
                                            <label id="componentNameLabel" for="componentName">{{ words.componentFirstUpper }} Name</label>
                                            <n-input v-if="isWritable" v-model:value="updatedComponent.name" />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.name" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && !isDocument">
                                            <label id="componentVersionSchemaLabel" for="componentVersionSchema">Version Schema</label>
                                            <n-select
                                                v-model:value="updatedComponent.versionSchema"
                                                placeholder="Choose or enter version schema"
                                                filterable
                                                tag
                                                :options="constants.VersionTypes" />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.versionSchema" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && myUser.installationType !== 'OSS' && !isDocument">
                                            <label id="componentVersionSchemaLabel" for="componentVersionSchema">Marketing Version</label>
                                            Enabled:  <n-switch v-model:value="marketingVersionEnabled" @update:value="toggleMarketingVersion"/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="marketingVersionEnabled && myUser.installationType !== 'OSS'">
                                            <label>Marketing Version Schema</label>
                                            <n-select
                                                v-model:value="updatedComponent.marketingVersionSchema"
                                                placeholder="Choose or enter marketing version schema"
                                                filterable
                                                tag
                                                :options="constants.VersionTypes" />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.marketingVersionSchema" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock featureBranchVersioning" v-if="updatedComponent && componentData && updatedComponent.type === 'COMPONENT' && !isDocument">
                                            <label id="componentFeatureBranchVersionSchemaLabel" for="componentFeatureBranchVersionSchema">Feature Branch Versioning Schema</label>
                                            <n-input v-if="isWritable" v-model:value="updatedComponent.featureBranchVersioning" />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.featureBranchVersioning" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label style="display: flex; align-items: center; gap: 6px;">
                                                <span>{{ words.branchFirstUpper }} Suffix Mode</span>
                                                <n-tooltip trigger="hover" placement="right">
                                                    <template #trigger>
                                                        <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                    </template>
                                                    <div style="max-width: 700px; white-space: pre-line;">{{ branchSuffixModeTooltip }}</div>
                                                </n-tooltip>
                                            </label>
                                            <n-select
                                                v-if="isWritable"
                                                :options="componentBranchSuffixModeOptions"
                                                v-model:value="componentBranchSuffixModeModel" />
                                            <n-input v-if="!isWritable" type="text" :value="componentBranchSuffixModeLabel" readonly/>
                                            <span class="text-muted" style="display: block; margin-top: 4px;">{{ componentBranchSuffixModeEffective }}</span>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label style="display: flex; align-items: center; gap: 6px;">
                                                <span>Component Origin</span>
                                                <n-tooltip trigger="hover" placement="right">
                                                    <template #trigger>
                                                        <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                    </template>
                                                    <div style="max-width: 700px; white-space: pre-line;">{{ isInternalTooltip }}</div>
                                                </n-tooltip>
                                            </label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <n-select
                                                    v-if="isWritable"
                                                    :options="isInternalOptions"
                                                    v-model:value="componentIsInternalModel" />
                                                <n-input v-if="!isWritable" type="text" :value="isInternalLabels[componentIsInternalModel]" readonly />
                                                <span v-if="componentIsInternalModel === 'EXTERNAL'" class="text-muted" style="margin-top: 4px; color: #f0a020;">
                                                    EXTERNAL components don't receive a platform-stamped sid PURL.
                                                </span>
                                            </div>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label style="display: flex; align-items: center; gap: 6px;">
                                                <span>sid PURL Override</span>
                                                <n-tooltip trigger="hover" placement="right">
                                                    <template #trigger>
                                                        <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                    </template>
                                                    <div style="max-width: 700px; white-space: pre-line;">{{ sidPurlOverrideTooltip }}</div>
                                                </n-tooltip>
                                            </label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <n-select
                                                    v-if="isWritable"
                                                    :options="sidPurlOverrideOptions"
                                                    v-model:value="componentSidPurlOverrideModel"
                                                    :disabled="sidPurlOverrideDisabled" />
                                                <n-input v-if="!isWritable" type="text" :value="sidPurlOverrideLabels[componentSidPurlOverrideModel]" readonly />
                                                <span v-if="sidPurlOverrideDisabled" class="text-muted" style="margin-top: 4px;">
                                                    {{ sidPurlOverrideDisabledReason }}
                                                </span>
                                            </div>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && componentIsInternalModel === 'INTERNAL'">
                                            <label style="display: flex; align-items: center; gap: 6px;">
                                                <span>sid Authority Segments (optional override)</span>
                                                <n-tooltip trigger="hover" placement="right">
                                                    <template #trigger>
                                                        <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                    </template>
                                                    <div style="max-width: 700px; white-space: pre-line;">{{ sidAuthoritySegmentsTooltip }}</div>
                                                </n-tooltip>
                                            </label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <n-dynamic-input
                                                    v-if="isWritable"
                                                    v-model:value="updatedComponent.sidAuthoritySegments"
                                                    :on-create="() => ''"
                                                    placeholder='e.g. "tenant.example.com"' />
                                                <n-input v-else type="text" :value="(updatedComponent.sidAuthoritySegments || []).join(' / ')" readonly />
                                                <span class="text-muted" style="margin-top: 4px;">
                                                    Optional. Leave empty to inherit. See tooltip for segment ordering.
                                                </span>
                                            </div>
                                        </div>
                                        <div class="versionSchemaBlock documentKind" v-if="updatedComponent && componentData && isDocument">
                                            <label for="componentKind">Component Kind</label>
                                            <n-input type="text" value="Document" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" data-testid="component-kind-document" v-if="updatedComponent && componentData && componentData.kind === 'DOCUMENT'">
                                            <label for="componentKind">Component Kind</label>
                                            <n-input type="text" value="Document" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && (componentData.type === 'COMPONENT') && supportsComponentKind && !isDocument && componentData.kind !== 'DOCUMENT'">
                                            <label  id="componentKindLabel" for="componentKind">Component Kind</label>
                                            <n-select v-if="isWritable" v-on:update:value="updateComponentKind" :options="[{label: 'Generic', value: 'GENERIC'}, {label: 'Helm', value: 'HELM'}]" v-model:value="updatedComponent.kind" clearable />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.kind" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="(updatedComponent && componentData && updatedComponent.kind === 'HELM' && updatedComponent.authentication  && supportsComponentKind)">
                                            <label id="componentAuthTypeLabel" for="componentAuthType">Component Auth Type</label>
                                            <n-select v-if="isWritable" :options="componentAuthTypes" v-model:value="updatedComponent.authentication.type" />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.authentication.type" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="(updatedComponent && componentData && updatedComponent.kind === 'HELM' && updatedComponent.authentication && updatedComponent.authentication.type !== 'NOCREDS' && isWritable)">
                                            <label id="componentAuthLoginLabel" for="componentAuthLogin">Component Auth Login Secret</label>
                                            <n-select :options="secrets" v-model:value="updatedComponent.authentication.login" />
                                        </div>
                                        <div class="versionSchemaBlock" v-if="(updatedComponent && componentData && updatedComponent.kind === 'HELM' && updatedComponent.authentication && updatedComponent.authentication.type !== 'NOCREDS' && isWritable)">
                                            <label id="componentAuthPasswordLabel" for="componentAuthPassword">Component Auth Password Secret</label>
                                            <n-select :options="secrets" v-model:value="updatedComponent.authentication.password" />
                                        </div>
                                        <div class="versionSchemaBlock" v-if="(updatedComponent && componentData && updatedComponent.kind === 'HELM' && isWritable)">
                                            <label>Helm Values File for Ephemerals</label>
                                            <n-input v-if="isWritable" v-model:value="updatedComponent.defaultConfig" />
                                            <n-input v-if="!isWritable" type="text" :value="updatedComponent.defaultConfig" readonly/>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && componentData.type === 'COMPONENT'">
                                            <label>VCS Repository</label>
                                            <n-select v-if="isWritable" :options="vcsRepos" v-model:value="updatedComponent.vcs" />
                                            <span v-if="!isWritable && updatedComponent.vcsRepositoryDetails">{{ updatedComponent.vcsRepositoryDetails.uri }}</span>
                                            <span v-if="!isWritable && !updatedComponent.vcsRepositoryDetails">Not Set</span>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && componentData.type === 'COMPONENT' && updatedComponent.vcsRepositoryDetails">
                                            <label>Repository Path</label>
                                            <n-input 
                                                v-if="isWritable" 
                                                v-model:value="updatedComponent.repoPath" 
                                                placeholder="e.g., services/auth, frontend/web" />
                                            <n-input 
                                                v-if="!isWritable" 
                                                type="text" 
                                                :value="updatedComponent.repoPath || 'Not Set'" 
                                                readonly />
                                        </div>
                                        <div class="identifierBlock" v-if="updatedComponent && componentData">
                                            <label>Identifiers</label>
                                            <n-dynamic-input v-if="isWritable" v-model:value="updatedComponent.identifiers" :on-create="onCreateIdentifier">
                                                <template #create-button-default>
                                                    Add Identifier
                                                </template>
                                                <template #default="{ value }">
                                                    <n-select style="width: 200px;" v-model:value="value.idType"
                                                        :options="constants.IdentifierTypes"
                                                        @update:value="() => { value.idValue = '' }" />
                                                    <n-select v-if="value.idType === 'SPECIFICATION'" style="width: 260px;"
                                                        v-model:value="value.idValue"
                                                        :options="constants.SpecificationTypes"
                                                        placeholder="Choose the document this component carries" />
                                                    <compliance-document-select v-else-if="value.idType === 'COMPLIANCE_DOCUMENT'" v-model:value="value.idValue" />
                                                    <n-input v-else type="text" minlength="100" v-model:value="value.idValue" />
                                                </template>
                                            </n-dynamic-input>
                                            <!-- div v-else>{{ resolvedVisibilityLabel }}</div -->
                                            <n-button type="warning" style="margin-top:10px;" v-if="isWritable && updatedComponent.identifiers && updatedComponent.identifiers.length > 0" @click="populateMissingComponentReleaseIdentifiers">Propagate To Releases With Missing Identifiers</n-button>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && myUser.installationType !== 'OSS'">
                                            <label>Approval Policy</label>
                                            <n-select
                                                v-if="isWritable"
                                                clearable
                                                placeholder="Select an approval policy (or clear to remove)"
                                                :options="approvalPolicies" v-model:value="updatedComponent.approvalPolicy" />
                                            <div v-else>{{ resolvedVisibilityLabel }}</div>
                                            <div v-if="effectiveApprovalPolicy" class="provenance" :class="provenanceClass" style="margin-top: 8px;">
                                                <div class="provenance-line">
                                                    <strong>Effective policy:</strong>
                                                    <span v-if="effectiveApprovalPolicy.source === 'PER_COMPONENT'">
                                                        <a v-if="canViewOrgPolicies && effectiveApprovalPolicy.approvalPolicy"
                                                            :href="policyLink(effectiveApprovalPolicy.approvalPolicy)"
                                                            target="_blank" rel="noopener"
                                                            title="Open policy in Org Settings (new tab)">
                                                            <code>{{ effectiveApprovalPolicy.approvalPolicyDetails?.policyName || effectiveApprovalPolicy.approvalPolicy }}</code>
                                                        </a>
                                                        <code v-else>{{ effectiveApprovalPolicy.approvalPolicyDetails?.policyName || effectiveApprovalPolicy.approvalPolicy }}</code>
                                                        (set directly on this {{ words.component }})
                                                    </span>
                                                    <span v-else-if="effectiveApprovalPolicy.source === 'ORG_RULE'">
                                                        <a v-if="canViewOrgPolicies && effectiveApprovalPolicy.approvalPolicy"
                                                            :href="policyLink(effectiveApprovalPolicy.approvalPolicy)"
                                                            target="_blank" rel="noopener"
                                                            title="Open policy in Org Settings (new tab)">
                                                            <code>{{ effectiveApprovalPolicy.approvalPolicyDetails?.policyName || effectiveApprovalPolicy.approvalPolicy }}</code>
                                                        </a>
                                                        <code v-else>{{ effectiveApprovalPolicy.approvalPolicyDetails?.policyName || effectiveApprovalPolicy.approvalPolicy }}</code>
                                                        — inherited from org rule <code>{{ effectiveApprovalPolicy.ruleName }}</code>
                                                    </span>
                                                    <span v-else>none — no per-{{ words.component }} reference and no matching org rule</span>
                                                </div>
                                                <div v-if="effectiveApprovalPolicy.perComponentPolicyArchived" class="provenance-warn">
                                                    The per-{{ words.component }} approval-policy reference points to an archived or
                                                    missing policy; resolution fell through to the org-wide rule list.
                                                </div>
                                                <div v-if="effectiveApprovalPolicy.alsoMatchedRuleNames && effectiveApprovalPolicy.alsoMatchedRuleNames.length" class="provenance-warn">
                                                    Other org rules also match this {{ words.component }}:
                                                    <code v-for="(n, i) in effectiveApprovalPolicy.alsoMatchedRuleNames" :key="n">{{ i ? ', ' : '' }}{{ n }}</code>.
                                                    First-match-wins; reorder in <em>Org Settings &rarr; Policies &rarr; Global Policy Assignment</em> to change priority.
                                                </div>
                                            </div>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && ownershipSupported">
                                            <label>Owner</label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <!-- No status chip and no reason line, in ANY state. The chip
                                                     used to report OWNED / NON_DURABLE / DEGRADED / ORPHANED; the
                                                     first two differ only on durability, which is a governance
                                                     signal rather than something an operator picking an owner acts
                                                     on, and rhythm asked for the whole label gone rather than just
                                                     the distinction. This block now answers one question: who owns
                                                     it. The backend still computes every status for the ownership
                                                     report, which is where coverage belongs. -->
                                                <div v-if="ownerLabel">{{ ownerLabel }}</div>
                                                <!-- Staged like every other core setting: picking (or clearing —
                                                     the X hands the component back to org team-assignment rules)
                                                     only stages the change; the shared Save Changes / Reset
                                                     Changes buttons commit or revert it with the rest. -->
                                                <div v-if="isWritable" style="display: flex; gap: 8px; margin-top: 8px; align-items: center;">
                                                    <n-select
                                                        style="width: 110px;"
                                                        v-model:value="ownerDraftType"
                                                        :options="[{label: 'Team', value: 'TEAM'}, {label: 'User', value: 'USER'}]"
                                                        @update:value="onOwnerTypeChange" />
                                                    <n-select
                                                        style="flex: 1; min-width: 0;"
                                                        filterable
                                                        clearable
                                                        v-model:value="ownerDraftRef"
                                                        :options="ownerDraftType === 'TEAM' ? userGroups : users"
                                                        :placeholder="ownerDraftType === 'TEAM' ? 'Pick a team' : 'Pick a user'" />
                                                </div>
                                                <span class="text-muted" style="margin-top: 4px;">
                                                    Who is accountable for this {{ words.component }}.
                                                </span>
                                            </div>
                                        </div>
                                        <!-- The Leads editor lived here; Owner above replaces it. Stored values are
                                             preserved and still readable over the API, but no longer shown. -->
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label>Stakeholder Contacts</label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <n-dynamic-input
                                                    v-if="isWritable"
                                                    v-model:value="updatedComponent.contacts"
                                                    :on-create="onCreateContact">
                                                    <template #create-button-default>
                                                        Add Contact
                                                    </template>
                                                    <template #default="{ value }">
                                                        <n-input style="margin-right: 8px;" v-model:value="value.name" placeholder="Name" />
                                                        <n-input v-model:value="value.contact" placeholder="Email / channel / phone" />
                                                    </template>
                                                </n-dynamic-input>
                                                <span v-else>
                                                    <span v-for="(c, i) in (updatedComponent.contacts || [])" :key="i">
                                                        {{ i ? '; ' : '' }}{{ c.name }}{{ c.contact ? ' (' + c.contact + ')' : '' }}
                                                    </span>
                                                    <span v-if="!updatedComponent.contacts || !updatedComponent.contacts.length">None</span>
                                                </span>
                                                <span class="text-muted" style="margin-top: 4px;">
                                                    Freeform contacts for stakeholders who are not registered ReARM users.
                                                </span>
                                            </div>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label>Team (derived)</label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <span>{{ (componentData.team || []).map((u) => u.name || u.email).join(', ') || 'None' }}</span>
                                                <span class="text-muted" style="margin-top: 4px;">
                                                    Org users with read/write access to this {{ words.component }} (inherited up the parent chain).
                                                </span>
                                            </div>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData && myUser.installationType !== 'OSS'">
                                            <label>Approvers (derived)</label>
                                            <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                <span>{{ (componentData.approvers || []).map((u) => u.name || u.email).join(', ') || 'None' }}</span>
                                                <span class="text-muted" style="margin-top: 4px;">
                                                    Org users holding an approval-role grant on this {{ words.component }}.
                                                </span>
                                            </div>
                                        </div>
                                        <div class="coreSettingsActions" v-if="hasCoreSettingsChanges && isWritable" style="margin-top: 20px;">
                                            <n-space>
                                                <n-button type="success" data-testid="component-settings-save" @click="save">
                                                    <template #icon>
                                                        <n-icon><Check /></n-icon>
                                                    </template>
                                                    Save Changes
                                                </n-button>
                                                <n-button type="warning" @click="resetCoreSettings">
                                                    <template #icon>
                                                        <n-icon><X /></n-icon>
                                                    </template>
                                                    Reset Changes
                                                </n-button>
                                            </n-space>
                                        </div>
                                    </n-tab-pane>
                                    <n-tab-pane name="licenseSupplier" tab="License & Supplier">
                                        <!-- SCORE-42: the declared licence and the supplier ReARM writes on the
                                             SBOM nodes it makes for this component's releases. Its own tab, apart
                                             from Core Settings and its coreSettingsActions bar (the device panels'
                                             lesson), with its own document, its own Save and its own baseline: the
                                             core-settings save sends the whole component and reads the response
                                             through COMPONENT_FULL_DATA, which must stay valid on a CE mirror that
                                             lacks these three fields. Read on mount, like the device window, so the
                                             tab needs no load of its own. Hidden when the read failed; the
                                             unsupported note only when the server cannot answer (schema drift). -->
                                        <div v-if="updatedComponent && componentData && declaredLicenseSupported && componentLicenseLoaded"
                                            style="margin-top: 22px;" data-testid="component-license-block">
                                            <label style="display: flex; align-items: center; gap: 6px; font-weight: bold;">
                                                <span>Declared licence and supplier</span>
                                                <n-tooltip trigger="hover" placement="right">
                                                    <template #trigger>
                                                        <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                    </template>
                                                    <div style="max-width: 700px; white-space: pre-line;">{{ COMPONENT_TOOLTIP }}</div>
                                                </n-tooltip>
                                            </label>
                                            <div class="versionSchemaBlock">
                                                <label>Licence expression</label>
                                                <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                    <n-input v-model:value="componentLicense.expression" :readonly="!isWritable"
                                                        :placeholder="EXPRESSION_PLACEHOLDER" data-testid="component-license"
                                                        @update:value="componentLicenseError = null" />
                                                    <span class="text-muted" style="margin-top: 4px;">{{ EXPRESSION_HINT }}</span>
                                                </div>
                                            </div>
                                            <div class="versionSchemaBlock">
                                                <label>Licence text URL</label>
                                                <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                    <n-input v-model:value="componentLicense.url" :readonly="!isWritable"
                                                        :placeholder="URL_PLACEHOLDER" data-testid="component-license-url"
                                                        @update:value="componentLicenseError = null" />
                                                    <span class="text-muted" style="margin-top: 4px;">{{ URL_HINT }}</span>
                                                </div>
                                            </div>
                                            <div class="versionSchemaBlock">
                                                <label>Supplier</label>
                                                <div style="display: flex; flex-direction: column; flex: 1; min-width: 0;">
                                                    <n-input v-model:value="componentLicense.supplier" :readonly="!isWritable"
                                                        :placeholder="SUPPLIER_PLACEHOLDER" data-testid="component-supplier"
                                                        @update:value="componentLicenseError = null" />
                                                    <span class="text-muted" style="margin-top: 4px;">{{ SUPPLIER_HINT }}</span>
                                                </div>
                                            </div>
                                            <n-button v-if="isWritable" size="small" type="primary" data-testid="component-license-save"
                                                :disabled="!declaredLicenseDiffers(componentLicense, componentLicenseBaseline) || savingComponentLicense"
                                                :loading="savingComponentLicense"
                                                @click="saveComponentLicense">Save licence and supplier</n-button>
                                            <n-alert v-if="componentLicenseError" type="error" :show-icon="true" data-testid="component-license-error"
                                                style="font-size: 12px; max-width: 720px; margin-top: 8px;">
                                                {{ componentLicenseError }}
                                            </n-alert>
                                        </div>
                                        <div v-if="updatedComponent && componentData && !declaredLicenseSupported"
                                            class="text-muted" style="margin-top: 22px;" data-testid="component-license-unsupported">{{ UNSUPPORTED_NOTE }}</div>
                                    </n-tab-pane>
                                    <n-tab-pane name="device" tab="Medical device" v-if="deviceWindowSupported">
                                        <!-- The Medical device tab (FDAW-18; the Device tab of FDAW-3, relabelled, the name kept): its own tab, apart from Core Settings. The window panel
                                             was once nested INSIDE coreSettingsActions, whose v-if is
                                             "hasCoreSettingsChanges && isWritable" -- the unsaved-changes action
                                             bar. So the panel appeared only after you had already edited some OTHER
                                             core setting, and vanished the moment you saved. On a freshly opened
                                             component, which is every reader following the walkthrough, it did not
                                             exist. Both panels are read on mount (loadDeviceWindow), so the tab
                                             needs no load of its own.
                                             THE DEVICE SUPPORT WINDOW LIVES HERE NOW (D7).
                                                 It was on the product RELEASE until 2026-09-10,
                                                 which meant one physical device could be described
                                                 by a dozen different end-of-support dates depending
                                                 on which firmware it happened to be running. A
                                                 support commitment that changes with every build is
                                                 not a commitment.

                                                 Hidden entirely when the backend cannot answer for
                                                 the field -- a CE mirror before the deferred sync.
                                                 Offering an editor whose save the server would
                                                 reject is worse than not offering it. -->
                                        <!-- Question 1, the device class (FDAW-18): Yes / No plus the 21 CFR 821
                                             checkbox, mapped to deviceClass by deviceClassFromAnswers. Until the
                                             class was editable here it could ONLY be set at creation
                                             (CreateComponent.vue), so the window panel below -- which correctly
                                             renders only for a device -- was unreachable for every component
                                             that already existed. D7 puts the section 524B commitment on the
                                             product component, so the component has to be able to become a device. -->
                                        <div v-if="deviceWindowSupported" style="margin-top: 22px;">
                                            <h4>{{ questionIsMedical(componentData?.name) }}</h4>
                                            <n-radio-group data-testid="device-is-medical" :value="isDeviceComponent"
                                                @update:value="setIsDevice" :disabled="!isWritable || savingDevice">
                                                <n-radio :value="true" label="Yes" />
                                                <n-radio :value="false" label="No" />
                                            </n-radio-group>
                                            <div v-if="componentData?.type === 'COMPONENT'" class="text-muted" data-testid="device-component-hint"
                                                style="font-size: 12px; max-width: 720px; margin-top: 6px;">{{ COMPONENT_DEVICE_HINT }}</div>
                                            <div v-if="isDeviceComponent" style="margin-top: 8px;">
                                                <n-checkbox data-testid="device-tracked-821" :checked="deviceClassEdit === 'MEDICAL_TRACKED'"
                                                    @update:checked="setTracked" :disabled="!isWritable || savingDevice">
                                                    {{ QUESTION_TRACKED_821 }}
                                                </n-checkbox>
                                            </div>
                                            <div class="text-muted" style="font-size: 12px; max-width: 720px; margin-top: 6px;">
                                                Answering No <strong>removes the device support dates</strong> entered
                                                below: only a medical device has them.
                                            </div>
                                            <div v-if="fdaHalfShown && !isDeviceComponent && setupStatus?.productState === 'ENABLED'"
                                                data-testid="device-fda-still-on" class="text-muted" style="font-size: 12px; margin-top: 6px;">
                                                {{ fdaStillOnLine(componentData?.name) }}
                                            </div>
                                        </div>

                                        <!-- FDAW-18, F-6: the UDI fields, read with the window and sent whole only
                                             when one of them changed (updateComponent replaces the profile whole).
                                             Where the setup is not served (CE) the tab saves through FDAW-3's
                                             updateComponent, which sends no profile, so the fields are not offered. -->
                                        <div v-if="deviceWindowSupported && isDeviceComponent && setupSupported" style="margin-top: 22px;"
                                            data-testid="device-udi-fields">
                                            <n-space vertical style="max-width: 720px;">
                                                <n-space align="center">
                                                    <span class="text-muted" style="font-size: 12px; width: 140px;">Issuing agency</span>
                                                    <n-select v-model:value="deviceProfile.issuingAgency" clearable style="width: 200px;"
                                                        :options="ISSUING_AGENCY_OPTIONS" :disabled="!isWritable || savingDevice" />
                                                </n-space>
                                                <div class="text-muted" data-testid="device-issuing-agency-help" style="font-size: 12px; margin-top: -4px;">{{ ISSUING_AGENCY_HELP }}</div>
                                                <n-space align="center">
                                                    <span class="text-muted" style="font-size: 12px; width: 140px;">UDI-bearing component</span>
                                                    <n-switch v-model:value="deviceProfile.udiBearing" :disabled="!isWritable || savingDevice" />
                                                </n-space>
                                                <div class="text-muted" data-testid="device-udi-bearing-help" style="font-size: 12px; margin-top: -4px;">{{ DEVICE_FIELD_HELP.udiBearing.text }} <a data-testid="device-udi-bearing-help-link" :href="DEVICE_FIELD_HELP.udiBearing.link.url" target="_blank" rel="noopener noreferrer">{{ DEVICE_FIELD_HELP.udiBearing.link.text }}</a></div>
                                                <n-space align="center">
                                                    <span class="text-muted" style="font-size: 12px; width: 140px;">Brand name</span>
                                                    <n-input v-model:value="deviceProfile.brandName" :maxlength="512" style="width: 360px;"
                                                        :disabled="!isWritable || savingDevice" />
                                                </n-space>
                                                <div class="text-muted" data-testid="device-brand-name-help" style="font-size: 12px; margin-top: -4px;">{{ DEVICE_FIELD_HELP.brandName.text }} <a data-testid="device-brand-name-help-link" :href="DEVICE_FIELD_HELP.brandName.link.url" target="_blank" rel="noopener noreferrer">{{ DEVICE_FIELD_HELP.brandName.link.text }}</a></div>
                                                <n-space align="center">
                                                    <span class="text-muted" style="font-size: 12px; width: 140px;">Company name</span>
                                                    <n-input v-model:value="deviceProfile.companyName" :maxlength="512" style="width: 360px;"
                                                        :disabled="!isWritable || savingDevice" />
                                                </n-space>
                                                <div class="text-muted" data-testid="device-company-name-help" style="font-size: 12px; margin-top: -4px;">{{ DEVICE_FIELD_HELP.companyName.text }} <a data-testid="device-company-name-help-link" :href="DEVICE_FIELD_HELP.companyName.link.url" target="_blank" rel="noopener noreferrer">{{ DEVICE_FIELD_HELP.companyName.link.text }}</a></div>
                                                <n-space align="center">
                                                    <span class="text-muted" style="font-size: 12px; width: 140px;">GMDN code</span>
                                                    <n-input v-model:value="deviceProfile.gmdnCode" :maxlength="512" style="width: 360px;"
                                                        :disabled="!isWritable || savingDevice" />
                                                </n-space>
                                                <div class="text-muted" data-testid="device-gmdn-code-help" style="font-size: 12px; margin-top: -4px;">{{ DEVICE_FIELD_HELP.gmdnCode.text }} <a data-testid="device-gmdn-code-help-link" :href="DEVICE_FIELD_HELP.gmdnCode.link.url" target="_blank" rel="noopener noreferrer">{{ DEVICE_FIELD_HELP.gmdnCode.link.text }}</a></div>
                                            </n-space>
                                        </div>

                                        <div v-if="deviceWindowSupported && isDeviceComponent"
                                            style="margin-top: 22px;">
                                            <h4>Device support window</h4>
                                            <n-alert type="default" :show-icon="false"
                                                style="font-size: 12px; margin: 8px 0 10px; max-width: 720px;">
                                                End of life is the last sale date; end of support is the
                                                date of the last security update. Under IMDRF N70 end of
                                                life normally comes first. Blank means <strong>not
                                                declared</strong>, which is a fact in its own right. For a
                                                subscription SaMD, end of life is the date you stop
                                                offering it to new customers.
                                                <span style="display:block; margin-top:6px;">
                                                    These dates apply to every release of this product,
                                                    unless a release sets its own end of support.
                                                </span>
                                            </n-alert>
                                            <n-space align="end" style="margin-bottom: 8px;">
                                                <div>
                                                    <div class="text-muted" style="font-size: 12px;">{{ EOS_FIELD_LABEL }}</div>
                                                    <n-date-picker v-model:formatted-value="deviceWindow.eos"
                                                        value-format="yyyy-MM-dd" type="date" clearable
                                                        @update:formatted-value="deviceWindowError = null"
                                                        :disabled="!isWritable || savingDevice" style="width: 200px;" />
                                                </div>
                                                <div>
                                                    <div class="text-muted" style="font-size: 12px;">{{ EOL_FIELD_LABEL }}</div>
                                                    <n-date-picker v-model:formatted-value="deviceWindow.eol"
                                                        value-format="yyyy-MM-dd" type="date" clearable
                                                        @update:formatted-value="deviceWindowError = null"
                                                        :disabled="!isWritable || savingDevice" style="width: 200px;" />
                                                </div>
                                            </n-space>
                                            <!-- FDAW-3, B3: the order of the two dates is a warning returned
                                                 with the save, never a refusal. Read back from the stored
                                                 window, so it shows for as long as the dates are in that order. -->
                                            <n-alert v-if="deviceWindowWarnings.length" type="warning" :show-icon="true"
                                                data-testid="component-device-window-warning"
                                                style="font-size: 12px; margin-bottom: 8px; max-width: 720px;">
                                                <div v-for="w in deviceWindowWarnings" :key="w.code">{{ w.message }}</div>
                                            </n-alert>
                                        </div>
                                        <n-alert v-if="deviceWindowError" type="error" :show-icon="true"
                                            style="font-size: 12px; margin-top: 8px; max-width: 720px;">
                                            {{ deviceWindowError }}
                                        </n-alert>
                                        <!-- FDAW-18, question 2: the product's FDA premarket package settings, for a
                                             device, on a Pro backend that answers the setup status. -->
                                        <div v-if="fdaHalfShown && isDeviceComponent" style="margin-top: 22px;">
                                            <h4>{{ QUESTION_FDA_PREMARKET }}</h4>
                                            <n-radio-group data-testid="device-fda-premarket" v-model:value="fdaPremarketEdit"
                                                :disabled="!isWritable || savingDevice">
                                                <n-radio value="ENABLED" label="Yes" />
                                                <n-radio value="DISABLED" label="No" />
                                            </n-radio-group>
                                            <div v-if="componentData?.type === 'COMPONENT'" class="text-muted" data-testid="device-component-fda-hint"
                                                style="font-size: 12px; max-width: 720px; margin-top: 6px;">{{ COMPONENT_FDA_PREMARKET_HINT }}</div>
                                            <div v-if="fdaPremarketEdit === 'ENABLED'" data-testid="device-fda-defaults"
                                                class="text-muted" style="font-size: 12px; margin-top: 6px;">
                                                <template v-if="fdaCustomized">
                                                    {{ fdaCustomizedLine(setupStatus?.productPackage?.sbomProfile) }}
                                                    <n-button text type="primary" size="small" @click="componentSettingsTab = 'regulatory'">Edit</n-button>
                                                </template>
                                                <template v-else>
                                                    {{ fdaDefaultsLine(setupStatus?.orgPackageProfile) }}
                                                    <n-button text type="primary" size="small" @click="componentSettingsTab = 'regulatory'">Customize</n-button>
                                                </template>
                                            </div>
                                            <!-- FDAW-81: what Yes does with the device support statement on this product -->
                                            <DeviceStatementSetupLine :status="setupStatus" :answer="fdaPremarketEdit" :component-type="componentData?.type"
                                                @edit="componentSettingsTab = 'regulatory'" />
                                            <!-- FDAW-78 3.6: the FDA texts block, the intro, the organization steps, the
                                                 must-fix alert and the step notes, in their own component. -->
                                            <MedicalDeviceSetupStatus :status="setupStatus" :step-notes="setupStepNotes"
                                                :org-uuid="componentData?.org" :fda-premarket="fdaPremarketEdit" />
                                        </div>
                                        <!-- FDAW-3, B8 / FDAW-18: one Save for the whole tab, like Core Settings: one
                                             setUpMedicalDevice (on CE, where the setup is not served, one
                                             updateComponent). "Complete setup" when only the caller's pending
                                             setup steps show the bar. -->
                                        <div class="deviceSettingsActions" v-if="(hasDeviceChanges || hasFdaChanges || canCompleteSetup) && isWritable" style="margin-top: 20px;">
                                            <n-space>
                                                <n-button v-if="hasDeviceChanges || hasFdaChanges" type="success" data-testid="component-device-save" @click="saveDevice" :loading="savingDevice">
                                                    <template #icon>
                                                        <n-icon><Check /></n-icon>
                                                    </template>
                                                    Save
                                                </n-button>
                                                <n-button v-else type="success" data-testid="device-complete-setup" @click="saveDevice" :loading="savingDevice">
                                                    <template #icon>
                                                        <n-icon><Check /></n-icon>
                                                    </template>
                                                    Complete setup
                                                </n-button>
                                                <n-button v-if="hasDeviceChanges || hasFdaChanges" type="warning" @click="resetDevice" :disabled="savingDevice">
                                                    <template #icon>
                                                        <n-icon><X /></n-icon>
                                                    </template>
                                                    Reset Changes
                                                </n-button>
                                            </n-space>
                                        </div>
                                    </n-tab-pane>
                                    <n-tab-pane name="safetyClass" tab="Safety class" v-if="safetyClassSupported && !isDocument">
                                        <ComponentSafetyClassPane :component-uuid="componentUuid" :device-class="componentData?.deviceClass || 'NONE'" />
                                    </n-tab-pane>
                                    <n-tab-pane name="tea" tab="TEA" v-if="teaProfilesAvailable(myUser.installationType)">
                                        <!-- Every edition (CE: the one `default` SBOM profile). Shown to everyone,
                                             writable by an admin, as the Guards tab. -->
                                        <TeaProfileEditor
                                            ref="teaEditor"
                                            :org-uuid="orguuid"
                                            scope="COMPONENT"
                                            :object-uuid="componentUuid"
                                            :object-name="componentData?.name"
                                            :object-is-product="componentData?.type === 'PRODUCT'"
                                            :object-archived="componentData?.status === 'ARCHIVED'"
                                            :is-writable="isAdmin"
                                            :is-org-admin="isAdmin"
                                            :perspective-options="teaPerspectiveOptions"
                                            :installation-type="myUser.installationType"
                                            @saved="loadTeaBanner"
                                            @removed="loadTeaBanner"/>
                                    </n-tab-pane>
                                    <n-tab-pane name="sbomProfiles" tab="SBOM Profiles" v-if="teaProfilesAvailable(myUser.installationType)">
                                        <h6>SBOM profiles at this {{ words.component }}</h6>
                                        <SbomProfileOverrides
                                            :org-uuid="orguuid"
                                            scope="COMPONENT"
                                            :object-uuid="componentUuid"
                                            :object-name="componentData?.name"
                                            :object-is-product="componentData?.type === 'PRODUCT'"
                                            :is-writable="isAdmin"
                                            :perspective-options="teaPerspectiveOptions"
                                            :installation-type="myUser.installationType"
                                            :names="teaPerspectiveNames()"
                                            @changed="reloadSbomConsumers" />
                                    </n-tab-pane>
                                    <n-tab-pane name="regulatory" tab="Regulatory" v-if="regulatoryPackagesAvailable(myUser.installationType) && fdaSwitch.offered">
                                        <h6>Regulatory package settings</h6>
                                        <PackageSettingsEditor
                                            ref="packageEditor"
                                            :org-uuid="orguuid"
                                            scope="COMPONENT"
                                            :object-uuid="componentUuid"
                                            :object-name="componentData?.name"
                                            :object-is-product="componentData?.type === 'PRODUCT'"
                                            :is-writable="isAdmin"
                                            :perspective-options="teaPerspectiveOptions"
                                            :installation-type="myUser.installationType"
                                            :names="teaPerspectiveNames()"
                                            @saved="loadSetupStatus"
                                            @removed="loadSetupStatus" />
                                    </n-tab-pane>
                                    <n-tab-pane name="outputTriggers" tab="Actions" v-if="myUser.installationType !== 'OSS' && !isDocument">
                                        <h4 style="margin-bottom: 8px;">{{ words.componentFirstUpper }} Local Actions</h4>
                                        <n-data-table :data="updatedComponent.outputTriggers ? updatedComponent.outputTriggers : []" :columns="outputTriggerTableFields" :row-key="dataTableUuidRowKey" />
                                        <Icon v-if="isWritable" class="clickable" size="25" title="Add Action" @click="resetOutputTrigger(); loadEnvTypes(); showCreateOutputTriggerModal = true">
                                            <CirclePlus />
                                        </Icon>
                                        <div class="coreSettingsActions" v-if="hasTriggerChanges && isWritable" style="margin-top: 20px;">
                                            <n-space>
                                                <n-button type="success" @click="saveTriggers">
                                                    <template #icon>
                                                        <n-icon><Check /></n-icon>
                                                    </template>
                                                    Save Changes
                                                </n-button>
                                                <n-button type="warning" @click="resetTriggers">
                                                    <template #icon>
                                                        <n-icon><X /></n-icon>
                                                    </template>
                                                    Reset Changes
                                                </n-button>
                                            </n-space>
                                        </div>
                                        <!-- Policy-Wide Actions — read-only display. These are owned by
                                             the approval policy, not the component. The local save
                                             path (`saveTriggers` → `updateComponent`) only ships local
                                             `outputTriggers`; policy-wide rows are never round-tripped
                                             on the component mutation. -->
                                        <div v-if="hasEffectivePolicy" style="margin-top: 28px;">
                                            <h4 style="margin-bottom: 8px;">Policy-Wide Actions</h4>
                                            <p v-if="policyGlobalOutputEvents.length === 0" class="text-muted">
                                                No policy-wide actions defined on the approval policy.
                                            </p>
                                            <template v-else>
                                                <p class="text-muted" style="font-size: 0.9em; margin-bottom: 6px;">
                                                    Actions defined on the approval policy. Read-only here — edit them on the policy itself.
                                                </p>
                                                <n-data-table :data="policyGlobalOutputEvents" :columns="outputTriggerTableFieldsReadOnly" :row-key="dataTableUuidRowKey" />
                                            </template>
                                        </div>
                                    </n-tab-pane>
                                    <n-tab-pane name="Input Events" tab="Rules" v-if="myUser.installationType !== 'OSS' && !isDocument">
                                        <h4 style="margin-bottom: 8px;">{{ words.componentFirstUpper }} Local Rules</h4>
                                        <n-data-table :data="updatedComponent.releaseInputTriggers ? updatedComponent.releaseInputTriggers : []" :columns="inputTriggerTableFields" :row-key="dataTableUuidRowKey" />
                                        <Icon v-if="isWritable" class="clickable" size="25" title="Add Rule" @click="resetInputTrigger(); showCreateInputTriggerModal = true">
                                            <CirclePlus />
                                        </Icon>
                                        <!-- Policy-Wide Rules — co-located with local rules per
                                             operator request. Toggle / override widgets save via the
                                             same `saveTriggers` button below, which ships both
                                             `releaseInputTriggers` (local) and `globalInputEventRefs`
                                             (opt-out / override records) on the component mutation. -->
                                        <div v-if="hasEffectivePolicy" style="margin-top: 28px;">
                                            <h4 style="margin-bottom: 8px;">Policy-Wide Rules</h4>
                                            <div v-if="policyGlobalInputEvents.length === 0" class="text-muted">
                                                No policy-wide rules defined on the approval policy.
                                            </div>
                                            <div v-else>
                                                <p class="text-muted" style="font-size: 0.9em; margin-bottom: 6px;">Policy-wide rules apply to this {{ words.component }} by default. Toggle a rule off to opt out, or override its actions locally.</p>
                                                <div v-for="gie in policyGlobalInputEvents" :key="gie.uuid" class="mb-3" style="border: 1px solid #e0e0e0; border-radius: 6px; padding: 12px;" :style="{ opacity: gie.enabled === false ? 0.7 : 1 }">
                                                    <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap;">
                                                        <n-switch
                                                            :value="isGlobalInputEventEnabled(gie.uuid)"
                                                            @update:value="(val: boolean) => toggleGlobalInputEventRef(gie.uuid, val)"
                                                            :disabled="!isWritable"
                                                        />
                                                        <strong>{{ gie.name }}</strong>
                                                        <n-tag v-if="gie.enabled === false" type="warning" size="small" round>Globally disabled</n-tag>
                                                        <n-tag v-if="teaPolicyRuleBadgeTitle(gie.uuid)" type="error" size="small" round :title="teaPolicyRuleBadgeTitle(gie.uuid) || ''" data-testid="tea-public-badge">PUBLIC</n-tag>
                                                        <span class="text-muted" style="font-size: 0.85em;">
                                                            ({{ gie.outputEvents?.length || 0 }} default action{{ gie.outputEvents?.length !== 1 ? 's' : '' }})
                                                        </span>
                                                    </div>
                                                    <div v-if="gie.enabled === false" style="margin-left: 28px; margin-top: 6px; font-size: 12px;" class="text-muted">
                                                        Disabled at the policy level — this rule will not fire for this {{ words.component }} regardless of the toggle above.
                                                    </div>
                                                    <div v-if="gie.preconditionCelExpression" style="margin-left: 28px; margin-top: 4px; font-size: 12px;">
                                                        <span class="text-muted" style="margin-right: 6px;">Precondition:</span>
                                                        <code>{{ gie.preconditionCelExpression }}</code>
                                                    </div>
                                                    <div style="margin-left: 28px; margin-top: 4px; font-size: 12px;">
                                                        <span class="text-muted" style="margin-right: 6px;">Condition:</span>
                                                        <code v-if="gie.celExpression">{{ gie.celExpression }}</code>
                                                        <span v-else class="text-muted">(none — rule will not fire)</span>
                                                    </div>
                                                    <!-- Default actions — visible whenever the local override
                                                         is OFF so operators can see the actions the rule will
                                                         fire by default. Hidden when the override is engaged
                                                         (the n-select below takes over and shows the local set). -->
                                                    <div v-if="!getGlobalInputEventRef(gie.uuid)?.overrideOutputEventsLocally"
                                                         style="margin-left: 28px; margin-top: 4px; font-size: 12px;">
                                                        <span class="text-muted" style="margin-right: 6px;">Default actions:</span>
                                                        <template v-if="gie.outputEvents && gie.outputEvents.length">
                                                            <n-tag v-for="oeUuid in gie.outputEvents" :key="oeUuid" size="small" round style="margin-right: 4px;">
                                                                {{ resolveGlobalOutputEventName(oeUuid) }}
                                                            </n-tag>
                                                        </template>
                                                        <span v-else class="text-muted">(none)</span>
                                                    </div>
                                                    <div v-if="isGlobalInputEventEnabled(gie.uuid)" style="margin-left: 28px; margin-top: 8px;">
                                                        <div style="display: flex; align-items: center; gap: 8px;">
                                                            <n-switch
                                                                :value="getGlobalInputEventRef(gie.uuid)?.overrideOutputEventsLocally || false"
                                                                @update:value="(val: boolean) => toggleOverrideOutputEvents(gie.uuid, val)"
                                                                :disabled="!isWritable"
                                                            />
                                                            <span>Override actions locally</span>
                                                            <n-button v-if="getGlobalInputEventRef(gie.uuid)?.overrideOutputEventsLocally"
                                                                size="tiny" quaternary type="warning"
                                                                @click="resetGlobalInputEventOverride(gie.uuid)"
                                                                :disabled="!isWritable">
                                                                Reset to Default
                                                            </n-button>
                                                        </div>
                                                        <div v-if="getGlobalInputEventRef(gie.uuid)?.overrideOutputEventsLocally" style="margin-top: 8px;">
                                                            <span style="color: #f0a020; font-size: 0.85em; font-weight: bold;">⚠ Actions are overridden locally</span>
                                                            <n-select
                                                                :value="getGlobalInputEventRef(gie.uuid)?.outputEventsOverride || []"
                                                                @update:value="(val: string[]) => updateOutputEventsOverride(gie.uuid, val)"
                                                                :options="allOutputEventsForOverride"
                                                                multiple
                                                                placeholder="Select actions to use instead"
                                                                :disabled="!isWritable"
                                                                style="margin-top: 4px;"
                                                            />
                                                        </div>
                                                    </div>
                                                </div>
                                            </div>
                                        </div>
                                        <div class="coreSettingsActions" v-if="hasTriggerChanges && isWritable" style="margin-top: 20px;">
                                            <n-space>
                                                <n-button type="success" @click="saveTriggers">
                                                    <template #icon>
                                                        <n-icon><Check /></n-icon>
                                                    </template>
                                                    Save Changes
                                                </n-button>
                                                <n-button type="warning" @click="resetTriggers">
                                                    <template #icon>
                                                        <n-icon><X /></n-icon>
                                                    </template>
                                                    Reset Changes
                                                </n-button>
                                            </n-space>
                                        </div>
                                        <n-modal
                                            v-model:show="showCreateInputTriggerModal"
                                            preset="dialog"
                                            :show-icon="false"
                                            style="width: 90%"
                                        >
                                            <n-form :model="inputTrigger">
                                                <h2>{{ inputTrigger.uuid ? 'Edit' : 'Add' }} Rule</h2>
                                                <n-space vertical size="large">
                                                    <n-form-item path="enabled">
                                                        <template #label><strong>Enabled</strong></template>
                                                        <n-switch v-model:value="inputTrigger.enabled" />
                                                        <n-text depth="3" style="font-size: 12px; margin-left: 10px;">
                                                            Disabled rules are skipped at evaluation time.
                                                        </n-text>
                                                    </n-form-item>
                                                    <n-form-item path="name">
                                                        <template #label><strong>Name</strong></template>
                                                        <n-input v-model:value="inputTrigger.name" required placeholder="Enter name" />
                                                    </n-form-item>
                                                    <n-form-item path="preconditionCelExpression">
                                                        <template #label>
                                                            <strong>Precondition (optional)</strong>
                                                            <n-tooltip trigger="hover" placement="top-start" style="max-width: 360px;">
                                                                <template #trigger>
                                                                    <n-icon size="14" style="margin-left: 6px; vertical-align: middle; cursor: help; color: #8a8a8a;"><QuestionMark /></n-icon>
                                                                </template>
                                                                A gate that decides whether the rule should run AT ALL. Evaluated before the Condition. If it returns false (or fails), the rule is skipped entirely — neither matched- nor else-branch actions fire, and PR snapshots render PENDING. Use it for "is the release ready to be evaluated?" — e.g. release.firstScanned == true. Leave empty to evaluate the rule on every release.
                                                            </n-tooltip>
                                                        </template>
                                                        <CelExpressionBuilder
                                                            v-model="inputTrigger.preconditionCelExpression"
                                                            @update:issues="(v: string[]) => { rulePreconditionIssues = v }"
                                                            :approval-entry-options="approvalEntryOptionsForTriggers"
                                                            :suppress-first-scanned-warning="true"
                                                            placeholder="When set, this CEL gates the whole rule. If it returns false (e.g. release hasn't been scanned yet), the rule is skipped entirely — neither matched nor else-branch actions fire."
                                                        />
                                                    </n-form-item>
                                                    <n-form-item path="celExpression">
                                                        <template #label>
                                                            <strong>Condition</strong>
                                                            <n-tooltip trigger="hover" placement="top-start" style="max-width: 360px;">
                                                                <template #trigger>
                                                                    <n-icon size="14" style="margin-left: 6px; vertical-align: middle; cursor: help; color: #8a8a8a;"><QuestionMark /></n-icon>
                                                                </template>
                                                                The rule's main test. Runs only if the Precondition passes (or is empty). When this CEL is true, the matched-branch actions fire. When it's false AND an else-branch is configured, those else-branch actions fire instead. Otherwise nothing fires.
                                                            </n-tooltip>
                                                        </template>
                                                        <CelExpressionBuilder
                                                            v-model="inputTrigger.celExpression"
                                                            @update:issues="(v: string[]) => { ruleConditionIssues = v }"
                                                            :approval-entry-options="approvalEntryOptionsForTriggers"
                                                            :error="celExpressionError"
                                                            :precondition-cel-expression="inputTrigger.preconditionCelExpression"
                                                            @set-precondition="(v: string) => { inputTrigger.preconditionCelExpression = v }"
                                                        />
                                                    </n-form-item>
                                                    <n-form-item path="inputTrigger.outputEvents">
                                                        <template #label><strong>Actions when condition is met</strong></template>
                                                        <n-space vertical size="small" style="width: 100%;">
                                                            <n-select v-model:value="inputTrigger.outputEvents"
                                                            :options="outputTriggersForInputForm" multiple
                                                            placeholder="Fired when the condition above is TRUE" />
                                                            <!-- Inline action create — creates a local
                                                                 component-level action and attaches its
                                                                 (temp) uuid back to the rule's true-branch
                                                                 list. The real uuid is assigned by the
                                                                 server when the user hits Save Changes. -->
                                                            <n-button v-if="isWritable" size="tiny" dashed @click="openCreateActionFromRule('true')">
                                                                + Create new action
                                                            </n-button>
                                                        </n-space>
                                                    </n-form-item>
                                                    <n-form-item path="inputTrigger.outputEventsOnFalse">
                                                        <template #label><strong>Actions when condition is NOT met (optional)</strong></template>
                                                        <n-space vertical size="small" style="width: 100%;">
                                                            <n-select v-model:value="inputTrigger.outputEventsOnFalse"
                                                            :options="outputTriggersForInputForm" multiple
                                                            placeholder="Optional — fired when the condition above is FALSE. Lets you express 'else B' in one rule." />
                                                            <n-button v-if="isWritable" size="tiny" dashed @click="openCreateActionFromRule('false')">
                                                                + Create new action
                                                            </n-button>
                                                        </n-space>
                                                    </n-form-item>
                                                    <n-space align="center" size="small">
                                                        <n-button @click="addInputTrigger" type="success"
                                                            :disabled="ruleConditionIssues.length > 0 || rulePreconditionIssues.length > 0"
                                                            data-testid="rule-save">
                                                            Save
                                                        </n-button>
                                                        <span v-if="ruleConditionIssues.length > 0 || rulePreconditionIssues.length > 0" style="font-size: 12px; color: #d03050;">
                                                            Complete the condition before saving.
                                                        </span>
                                                    </n-space>
                                                </n-space>
                                            </n-form>
                                        </n-modal>
                                    </n-tab-pane>
                                    <n-tab-pane name="locks" tab="Locks" v-if="myUser.installationType !== 'OSS'">
                                        <!-- Gated like the other Pro panels for now: locks are CE
                                             in the backend design, but the CE schema has none of
                                             these fields until the sync lands, so offering the tab
                                             there would open onto a GraphQL error. -->
                                        <ComponentLocks
                                            :org-uuid="orguuid"
                                            :component-uuid="componentUuid"
                                            :is-writable="isAdmin"
                                            :component-word="words.component"
                                            @component-written="ownComponentWrite"/>
                                    </n-tab-pane>
                                    <n-tab-pane name="actionGuards" tab="Guards" v-if="myUser.installationType !== 'OSS'">
                                        <!-- Shown to everyone: what a release is held to is worth
                                             knowing whether or not you may change it. Editing
                                             needs the component ADMIN the backend asks for. -->
                                        <ActionGuards
                                            scope="COMPONENT"
                                            :uuid="componentUuid"
                                            :is-writable="isAdmin"
                                            :component-word="words.component"
                                            @component-written="ownComponentWrite"/>
                                    </n-tab-pane>
                                    <n-tab-pane v-if="false" name="Environment Mapping">
                                        <div v-if="isWritable" class="envBranchMapBlock">
                                            <h6><strong>What {{ words.branch }} to use for which environment for invidual deployment?</strong></h6>
                                            <div>
                                                <div v-for="et in environmentTypes" :key="et">
                                                    <div class="etName">{{ et }}</div>
                                                    <n-select v-on:update:value="value => {updatedComponent.envBranchMap[et] = value; save()}" :options="branchesForEnvMapping" v-model:value="updatedComponent.envBranchMap[et]" />
                                                </div>
                                            </div>
                                        </div>
                                    </n-tab-pane>
                                    <n-tab-pane v-if="false" name="Admin Zone">
                                        <div class="versionSchemaBlock" v-if="false && resourceGroups && updatedComponent && componentData && updatedComponent.resourceGroup">
                                            <label id="resourceGroupLabel">Resource Group</label>
                                            <n-select
                                                v-if="isAdmin"
                                                v-on:update:value="value => {updatedComponent.resourceGroup = value; updateComponentResourceGroup()}" :options="resourceGroups" v-model:value="updatedComponent.resourceGroup" />
                                            <div v-else>{{ resourceGroupMap[updatedComponent.resourceGroup] }} </div>
                                        </div>
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label id="visibilityLabel">Visibility</label>
                                            <n-select
                                                v-if="isAdmin"
                                                @update:value="value => setComponentVisibility(value)" :options="visibilities" :value="updatedComponent.visibilitySetting" />
                                            <div v-else>{{ resolvedVisibilityLabel }}</div>
                                        </div>
                                    </n-tab-pane>
                                    <n-tab-pane v-if="isAdmin && myUser.installationType !== 'OSS'" name="Admin Settings">
                                        <div class="versionSchemaBlock" v-if="updatedComponent && componentData">
                                            <label>Perspectives</label>
                                            <n-select
                                                v-if="perspectiveOptions.length > 0"
                                                v-model:value="selectedPerspectives"
                                                :options="perspectiveOptions"
                                                multiple
                                                placeholder="Select perspectives" />
                                            <span v-else style="color: #888; font-size: 0.9em;">No manually created perspectives defined. You can create them via Organization Settings -&gt; Perspectives tab.</span>
                                        </div>
                                        <div class="coreSettingsActions" v-if="hasPerspectiveChanges" style="margin-top: 20px;">
                                            <n-space>
                                                <n-button type="success" @click="savePerspectives">
                                                    <template #icon>
                                                        <n-icon><Check /></n-icon>
                                                    </template>
                                                    Save Changes
                                                </n-button>
                                                <n-button type="warning" @click="resetPerspectives">
                                                    <template #icon>
                                                        <n-icon><X /></n-icon>
                                                    </template>
                                                    Reset Changes
                                                </n-button>
                                            </n-space>
                                        </div>

                                        <div class="dangerZone">
                                            <h5 class="dangerZoneHeader">Danger Zone</h5>
                                            <p class="dangerZoneCopy">
                                                Archiving the {{ words.component }} hides it from the active component
                                                list. Existing releases keep their data and historical lookups stay
                                                resolvable, but no new releases can be minted against an archived
                                                {{ words.component }}. A {{ words.component }} that holds package versions
                                                can be archived only after the zip of each version has been downloaded.
                                            </p>
                                            <n-button v-if="isWritable" type="error" @click="archiveComponent">
                                                <template #icon>
                                                    <n-icon><Trash /></n-icon>
                                                </template>
                                                Archive {{ words.componentFirstUpper }}
                                            </n-button>
                                        </div>
                                    </n-tab-pane>
                                </n-tabs>

                                        <n-modal
                                            v-model:show="showCreateOutputTriggerModal"
                                            preset="dialog"
                                            :show-icon="false"
                                            style="width: 90%"
                                        >
                                            <n-form :model="outputTrigger">
                                                <h2>Add or Update Action</h2>
                                                <n-space vertical size="large">
                                                    <n-form-item label="Name" path="name">
                                                        <n-input v-model:value="outputTrigger.name" required placeholder="Enter name" />
                                                    </n-form-item>
                                                    <n-form-item label="Type" path="type">
                                                        <n-select v-model:value="outputTrigger.type" required 
                                                            v-on:update:value="value => {if (value === 'EMAIL_NOTIFICATION') loadUsers()}"
                                                            :options="outputTriggerTypeOptionsForSelect" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'TEA_PUBLISH' || outputTrigger.type === 'TEA_HIDE'" label="Settings">
                                                        <span class="text-muted">None: the effective TEA profile at firing time decides what is published or hidden.</span>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'RELEASE_LIFECYCLE_CHANGE'" label="Lifecycle To Change To" path="toReleaseLifecycle">
                                                        <n-select v-model:value="outputTrigger.toReleaseLifecycle" required :options="outputTriggerLifecycleOptions" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER'" label="Choose CI Integration" path="integration">
                                                        <n-select
                                                            v-model:value="outputTrigger.integration"
                                                            placeholder="Select Integration"
                                                            :options="ciIntegrationsForSelect" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'GITHUB'" label="Installation ID" path="schedule">
                                                        <n-input v-model:value="outputTrigger.schedule" required placeholder="Enter GitHub Installation ID" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'GITHUB'" label="Name of GitHub Actions Event" path="eventType">
                                                        <n-input v-model:value="outputTrigger.eventType" placeholder="Enter Name of GitHub Actions Event" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'GITHUB'" label="Optional Client Payload JSON" path="clientPayload">
                                                        <n-input v-model:value="outputTrigger.clientPayload" required placeholder="Enter Additional Optional Client Payload JSON" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'GITLAB'" label="GitLab Schedule Id" path="schedule">
                                                        <n-input type="number" v-model:value="outputTrigger.schedule" required placeholder="Enter numeric GitLab Schedule Id" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && (selectedCiIntegration.type === 'GITHUB' || selectedCiIntegration.type === 'GITLAB')" label="CI Repository (override)" path="vcs">
                                                        <div style="display: flex; flex-direction: column; gap: 4px; width: 100%;">
                                                            <n-select :options="vcsRepos" v-model:value="outputTrigger.vcs" placeholder="Leave empty to use the component's VCS" clearable />
                                                            <span v-if="outputTrigger.vcs" style="font-size: 12px; color: #888;">
                                                                Override active. Component VCS will not be used for this trigger.
                                                            </span>
                                                            <span v-else-if="updatedComponent.vcs" style="font-size: 12px; color: #888;">
                                                                Will use component's VCS at fire time: {{ getVcsRepoObjById(updatedComponent.vcs)?.uri || updatedComponent.vcs }}
                                                            </span>
                                                            <span v-else style="font-size: 12px; color: #c95900;">
                                                                ⚠ Component has no VCS configured — pick an override here, or set a VCS on the component, otherwise this trigger cannot be saved.
                                                            </span>
                                                        </div>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'JENKINS'" label="Jenkins Job Name" path="schedule">
                                                        <n-input v-model:value="outputTrigger.schedule" required placeholder="Jenkins Job Name" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'ADO'" label="Azure DevOps Project Name" path="eventType">
                                                        <n-input v-model:value="outputTrigger.eventType" required placeholder="Enter Azure DevOps project name" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'ADO'" label="Pipeline Definition ID" path="schedule">
                                                        <n-input v-model:value="outputTrigger.schedule" required placeholder="Enter Pipeline Definition ID" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration && selectedCiIntegration.type === 'ADO'" label="Optional Parameters" path="clientPayload">
                                                        <n-input v-model:value="outputTrigger.clientPayload" placeholder="Enter Optional Parameters (JSON)" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" label="Choose Validation Integration" path="integration">
                                                        <n-select
                                                            v-model:value="outputTrigger.integration"
                                                            placeholder="Select GitHub Validate Integration"
                                                            :options="validationIntegrationsForSelect" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" label="Installation ID" path="schedule">
                                                        <n-input v-model:value="outputTrigger.schedule" required placeholder="Enter GitHub Installation ID" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" label="VCS Repository (override)" path="vcs">
                                                        <div style="display: flex; flex-direction: column; gap: 4px; width: 100%;">
                                                            <n-select :options="vcsRepos" v-model:value="outputTrigger.vcs" placeholder="Leave empty to use the component's VCS" clearable />
                                                            <span v-if="outputTrigger.vcs" style="font-size: 12px; color: #888;">
                                                                Override active. Component VCS will not be used for this trigger.
                                                            </span>
                                                            <span v-else-if="updatedComponent.vcs" style="font-size: 12px; color: #888;">
                                                                Will use component's VCS at fire time: {{ getVcsRepoObjById(updatedComponent.vcs)?.uri || updatedComponent.vcs }}
                                                            </span>
                                                            <span v-else style="font-size: 12px; color: #c95900;">
                                                                ⚠ Component has no VCS configured — pick an override here, or set a VCS on the component, otherwise this trigger cannot be saved.
                                                            </span>
                                                        </div>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" label="Conclusion" path="eventType">
                                                        <n-select v-model:value="outputTrigger.eventType" required :options="externalValidationConclusionOptions" placeholder="Select check-run conclusion" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" path="clientPayload">
                                                        <template #label>
                                                            <span style="display: inline-flex; align-items: center; gap: 6px;">
                                                                Optional Output JSON (title / summary / text)
                                                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                                                    <template #trigger>
                                                                        <n-icon size="16" class="clickable"><InfoCircle /></n-icon>
                                                                    </template>
                                                                    Static JSON. When set, ReARM sends this as the GitHub check-run "output" verbatim — title, summary and text fields all replace ReARM's defaults (including the auto metrics summary). Leave empty to keep defaults. Use the Dynamic CEL field below if you need per-release values.
                                                                </n-tooltip>
                                                                <n-button text type="primary" size="tiny" @click="populateOutputTriggerClientPayloadDefault">
                                                                    <template #icon><n-icon><Clipboard /></n-icon></template>
                                                                    Use template
                                                                </n-button>
                                                            </span>
                                                        </template>
                                                        <n-input v-model:value="outputTrigger.clientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" placeholder='{"title":"...","summary":"...","text":"..."}' />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" path="celClientPayload">
                                                        <template #label>
                                                            <span style="display: inline-flex; align-items: center; gap: 6px;">
                                                                Dynamic output (CEL string expression)
                                                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                                                    <template #trigger>
                                                                        <n-icon size="16" class="clickable"><InfoCircle /></n-icon>
                                                                    </template>
                                                                    CEL expression evaluated at fire time against the release. Result must be a JSON string with title / summary / text — it overwrites the Optional Output JSON above for this dispatch. Available bindings: release.version, release.lifecycle, release.criticalVulns, release.highVulns, release.mediumVulns, release.lowVulns, release.securityViolations, release.licenseViolations, release.operationalViolations.
                                                                </n-tooltip>
                                                                <n-button text type="primary" size="tiny" @click="populateOutputTriggerCelClientPayloadDefault">
                                                                    <template #icon><n-icon><Clipboard /></n-icon></template>
                                                                    Use template
                                                                </n-button>
                                                            </span>
                                                        </template>
                                                        <n-input v-model:value="outputTrigger.celClientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" style="font-family: monospace;" placeholder='"{\"title\":\"ReARM verdict: \" + ...}"' />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EXTERNAL_VALIDATION'" label="Override Check Name (optional)" path="checkName">
                                                        <n-input v-model:value="outputTrigger.checkName" :placeholder="'Defaults to rearm/' + (updatedComponent.name || '<component>')" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'PR_COMMENT'" label="Choose Validation Integration" path="integration">
                                                        <n-select
                                                            v-model:value="outputTrigger.integration"
                                                            placeholder="Select GitHub Validate Integration"
                                                            :options="validationIntegrationsForSelect" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'PR_COMMENT'" label="Installation ID" path="schedule">
                                                        <n-input v-model:value="outputTrigger.schedule" required placeholder="Enter GitHub Installation ID" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'PR_COMMENT'" path="clientPayload">
                                                        <template #label>
                                                            <span style="display: inline-flex; align-items: center; gap: 6px;">
                                                                Optional Comment Suffix (markdown)
                                                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                                                    <template #trigger>
                                                                        <n-icon size="16" class="clickable"><InfoCircle /></n-icon>
                                                                    </template>
                                                                    Static markdown appended to ReARM's auto-generated PR comment body (header / metrics / PR conditions are kept). Use this for organisation-wide footers — links to runbooks, escalation contacts, etc. Leave empty to use the default body unchanged.
                                                                </n-tooltip>
                                                            </span>
                                                        </template>
                                                        <n-input v-model:value="outputTrigger.clientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" placeholder="### See also&#10;- [Runbook](https://...)" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'PR_COMMENT'" path="celClientPayload">
                                                        <template #label>
                                                            <span style="display: inline-flex; align-items: center; gap: 6px;">
                                                                Dynamic Comment Suffix (CEL string expression)
                                                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                                                    <template #trigger>
                                                                        <n-icon size="16" class="clickable"><InfoCircle /></n-icon>
                                                                    </template>
                                                                    CEL expression evaluated at fire time. Result must be a markdown string. Appended to the auto-generated body — additive, not a replacement (contrast with External Validation, which substitutes). Available bindings: release.version, release.lifecycle, release.criticalVulns, release.highVulns, release.mediumVulns, release.lowVulns, release.securityViolations, release.licenseViolations, release.operationalViolations.
                                                                </n-tooltip>
                                                            </span>
                                                        </template>
                                                        <n-input v-model:value="outputTrigger.celClientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" style="font-family: monospace;" placeholder='"_Triggered for release " + release.version + "._"' />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EMAIL_NOTIFICATION'" label="Users to notify" path="users">
                                                        <n-select v-model:value="outputTrigger.users" tag multiple required :options="users" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EMAIL_NOTIFICATION'" label="Email Message Contents" path="notificationMessage">
                                                        <n-input v-model:value="outputTrigger.notificationMessage" placeholder="Email Message Contents (i.e. 'Release ready to ship.')" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'EMAIL_NOTIFICATION'" label="Dynamic message (CEL string expression)" path="celClientPayload">
                                                        <n-input v-model:value="outputTrigger.celClientPayload" style="font-family: monospace;" placeholder='"Release " + release.version + " reached " + release.lifecycle' />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'INTEGRATION_TRIGGER'" label="Dynamic client payload (CEL string expression)" path="celClientPayload">
                                                        <n-input v-model:value="outputTrigger.celClientPayload" style="font-family: monospace;" placeholder='"refs/tags/" + release.version' />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'VDR_SNAPSHOT_ARTIFACT'" label="Include Suppressed Vulnerabilities" path="includeSuppressed">
                                                        <n-switch v-model:value="outputTrigger.includeSuppressed" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'VDR_SNAPSHOT_ARTIFACT'" label="Snapshot tagging">
                                                        <n-radio-group v-model:value="snapshotMode">
                                                            <n-space>
                                                                <n-radio value="NONE">None (date-stamped)</n-radio>
                                                                <n-radio value="APPROVAL">Tag by approval entry</n-radio>
                                                                <n-radio value="LIFECYCLE">Tag by lifecycle</n-radio>
                                                            </n-space>
                                                        </n-radio-group>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'VDR_SNAPSHOT_ARTIFACT' && snapshotMode === 'APPROVAL'" label="Snapshot approval entry">
                                                        <n-select v-model:value="outputTrigger.snapshotApprovalEntry" :options="approvalEntryOptionsForTriggers" placeholder="Select approval entry" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'VDR_SNAPSHOT_ARTIFACT' && snapshotMode === 'LIFECYCLE'" label="Snapshot lifecycle">
                                                        <n-select v-model:value="outputTrigger.snapshotLifecycle" :options="outputTriggerLifecycleOptions" placeholder="Select lifecycle" />
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'ADD_APPROVED_ENVIRONMENT'" label="Approved Environment" path="approvedEnvironment">
                                                        <n-select v-model:value="outputTrigger.approvedEnvironment" filterable :options="environmentTypeOptions" placeholder="Select an environment (e.g. UAT)" />
                                                    </n-form-item>
                                                    <!-- LOCK. Unlike every other action, this one outlives the release that
                                                         fired it, which is why it asks who may clear it and on what terms. -->
                                                    <n-form-item v-if="outputTrigger.type === 'LOCK'" label="What to lock" path="lockScope">
                                                        <n-radio-group v-model:value="outputTrigger.lockScope">
                                                            <n-radio value="BRANCH">The {{ words.branch }} the release is on</n-radio>
                                                            <n-radio value="COMPONENT">The whole {{ words.component }}</n-radio>
                                                        </n-radio-group>
                                                        <template #feedback>
                                                            A lock refuses version assignment, release creation and release
                                                            content on what it covers, until somebody releases it. Reading,
                                                            and moving releases that already exist, are untouched.
                                                        </template>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'LOCK'" label="Who may release it" path="lockUnlockLevel">
                                                        <n-radio-group v-model:value="outputTrigger.lockUnlockLevel">
                                                            <n-radio value="AGENT">Any recognized principal, including an agent through the API</n-radio>
                                                            <n-radio value="HUMAN">Any user, but not an agent</n-radio>
                                                            <n-radio value="ADMIN">An administrator</n-radio>
                                                        </n-radio-group>
                                                        <template #feedback>
                                                            A disowned or contested commit raises this to administrator on its
                                                            own, whatever is chosen here.
                                                        </template>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'LOCK'" label="What must be true first" path="lockAttestationRequirement">
                                                        <n-radio-group v-model:value="outputTrigger.lockAttestationRequirement">
                                                            <n-radio value="NONE">Nothing — whoever holds the level above just releases it</n-radio>
                                                            <n-radio value="ANY">Every cause claimed by anyone</n-radio>
                                                            <n-radio value="HUMAN">Every cause claimed by a person</n-radio>
                                                        </n-radio-group>
                                                        <template #feedback>
                                                            The causes are the release that failed this rule and every commit in
                                                            it nobody is accountable for. With "claimed by anyone" the lock
                                                            releases itself the moment the last one is claimed — which is the
                                                            shape that lets an agent fix its own mistake and carry on.
                                                        </template>
                                                    </n-form-item>
                                                    <n-form-item v-if="outputTrigger.type === 'LOCK'" label="Reason" path="lockReason">
                                                        <n-input v-model:value="outputTrigger.lockReason"
                                                            placeholder="e.g. a commit in this build is not recognized" />
                                                        <template #feedback>
                                                            Shown verbatim in every refusal, so write it for whoever hits it.
                                                            Defaults to this action's name.
                                                        </template>
                                                    </n-form-item>
                                                    <n-button @click="addOutputTrigger" type="success">
                                                        Save
                                                    </n-button>
                                                </n-space>
                                            </n-form>
                                        </n-modal>
                            </n-modal>
                            <n-modal
                                v-model:show="showCloneBranchModal"
                                preset="dialog"
                                :show-icon="false"
                                style="width: 90%"
                                :title="'Clone ' + words.branchFirstUpper + ' from ' + cloneBrProps.originalBranch.name"
                                :hide-footer="true"
                                >
                                <n-form
                                    :model="cloneBrProps">
                                    <n-space vertical size="large">
                                        <label>Name of new {{ words.branchFirstUpper }}</label>
                                        <n-input
                                            v-model:value="cloneBrProps.name"
                                            required
                                            :placeholder="'Enter cloned ' + words.branchFirstUpper + ' name'" />
                                        <label>Version schema of new {{ words.branchFirstUpper }} (defaults to the {{ words.branchFirstUpper.toLowerCase() }} schema of {{ componentData.name }}: {{ componentData.featureBranchVersioning || 'not set' }})</label>
                                        <n-select
                                            v-model:value="cloneBrProps.schema"
                                            tag
                                            filterable
                                            :placeholder="'Select version schema for ' + words.branchFirstUpper"
                                            :options="constants.BranchVersionTypes" />
                                        <n-input
                                            v-if="cloneBrProps.schema === 'custom_version'"
                                            v-model:value="customCloneVersionSchema"
                                            placeholder="Custom Version Schema" />
                                        <label>Type of new {{ words.branchFirstUpper }}</label>
                                        <n-select
                                            placeholder="Please choose type"
                                            v-model:value="cloneBrProps.type"
                                            :options="branchTypes"
                                            required />
                                        <div class="buttonBlock">
                                            <n-button type="success" @click="cloneBranchSubmit">Submit</n-button>
                                            <n-button type="warning" @click="cloneBranchReset">Reset</n-button>
                                        </div>
                                    </n-space>
                                </n-form>
                            </n-modal>
                        </div>
                    </div>
                </div>
                <!-- The board it belongs to and its rounds, under the component's title (RD2-24). -->
                <document-component-panel v-if="isDocument" :component="componentData" :org-uuid="componentData?.org"
                                          :base-branch-uuid="baseBranchUuid"/>
                <div class="componentDetails" v-if="!isDocument">
                    <!-- FDAW-256: an organization administrator learns where the organization's switch turns Submissions on. -->
                    <div v-if="submissionsSwitchOffHint" class="text-muted" data-testid="submissions-switch-off-hint"
                         style="font-size: 12px; margin-bottom: 6px;">{{ SUBMISSIONS_SWITCH_OFF_HINT_LEAD }}<router-link
                         data-testid="submissions-switch-off-hint-link" :to="orgRegulatoryRoute">{{ SUBMISSIONS_SWITCH_OFF_HINT_LINK }}</router-link>{{ SUBMISSIONS_SWITCH_OFF_HINT_TAIL }}</div>
                    <n-tabs ref="componentTabsRef" v-if="componentData" v-model:value="selectedTab" type="line" show-scroll-button @update:value="handleTabChange" animated v-tabs-a11y>
                        <n-tab-pane name="latest" tab="Latest">
                            <latest-releases-of-component
                                :componentUuid="componentUuid"
                                :orgUuid="String(route.params.orguuid)"
                                :selectedBranchUuid="selectedBranchUuid"
                                :featureSetLabel="words.branchFirstUpper"
                                :refreshToken="latestRefreshToken"
                                @selectBranch="selectBranchFromLatest" />
                        </n-tab-pane>
                        <n-tab-pane name="branches" :tab="componentData.type === 'COMPONENT' ? 'Branches' : words.branchFirstUpper + 's'">
                            <div v-if="bulkArchiveMode" data-testid="bulk-archive-bar" style="display: flex; align-items: center; gap: 8px; margin-bottom: 8px;">
                                <n-button size="small" @click="checkedBranchKeys = selectableKeys(branches)">Select all</n-button>
                                <n-button size="small" @click="checkedBranchKeys = []">Clear</n-button>
                                <span>{{ checkedBranchKeys.length }} selected</span>
                                <n-button size="small" type="error" data-testid="bulk-archive-run" :disabled="checkedBranchKeys.length === 0 || bulkArchiveRunning" @click="runBulkArchive('branches')">Archive selected ({{ checkedBranchKeys.length }})</n-button>
                            </div>
                            <n-data-table :data="branches" :columns="branchColumns" :row-props="rowProps" :row-class-name="branchRowClassName" :row-key="branchTableRowKey" v-model:checked-row-keys="checkedBranchKeys" />
                        </n-tab-pane>
                        <n-tab-pane v-if="componentData?.type === 'PRODUCT' && submissionsAvailable(myUser.installationType) && fdaSwitch.offered" name="submissions" tab="Submissions">
                            <ProductSubmissionsPanel
                                :org-uuid="orguuid"
                                :component-uuid="componentUuid"
                                :component-name="componentData?.name"
                                :branches="branches"
                                :is-writable="isWritable"
                                :installation-type="myUser.installationType"
                                :can-configure="isAdmin"
                                :refresh-token="latestRefreshToken" />
                        </n-tab-pane>
                        <n-tab-pane v-if="componentData.type === 'COMPONENT'" name="tags" tab="Tags">
                            <div v-if="bulkArchiveMode" data-testid="bulk-archive-bar" style="display: flex; align-items: center; gap: 8px; margin-bottom: 8px;">
                                <n-button size="small" @click="checkedTagKeys = selectableKeys(tags)">Select all</n-button>
                                <n-button size="small" @click="checkedTagKeys = []">Clear</n-button>
                                <span>{{ checkedTagKeys.length }} selected</span>
                                <n-button size="small" type="error" data-testid="bulk-archive-run" :disabled="checkedTagKeys.length === 0 || bulkArchiveRunning" @click="runBulkArchive('tags')">Archive selected ({{ checkedTagKeys.length }})</n-button>
                            </div>
                            <n-data-table :data="tags" :columns="tagFields" :row-props="rowProps" :row-class-name="branchRowClassName" :row-key="branchTableRowKey" v-model:checked-row-keys="checkedTagKeys" />
                        </n-tab-pane>
                    </n-tabs>
                </div>
            </n-gi>
            <n-gi v-if="!isDocument && !wideTab" span="7">
                <div v-if="marketingVersionEnabled" class="marketingReleases">
                    <mrkt-releases-of-component :component="updatedComponent.uuid" />
                </div>
                <div class="branchDetails">
                    <branch-view :branchUuidProp="selectedBranchUuid" :prnumberprop="routePrnumber" v-if="selectedBranchUuid" />
                </div>
            </n-gi>
        </n-grid>
    </div>
</template>

<script lang="ts">
export default {
    name: 'ComponentView',
}
</script>

<script lang="ts" setup>
import { ComputedRef, ref, Ref, computed, h, onMounted, reactive, watch } from 'vue'
import type { Component } from 'vue'
import { useStore } from 'vuex'
import { useRoute, useRouter } from 'vue-router'
import { NAlert, NDatePicker, NIcon, NModal, NTabs, NTabPane, NForm, NFormItem, NInput, NInputNumber, NButton, NSelect, NSpace, NRadio, NRadioGroup, NDataTable, NotificationType, useNotification, NCheckbox, NCheckboxGroup, NSwitch, NTag, NText, NTooltip, DataTableColumns, NDynamicInput, NGrid, NGi, FormInst, FormRules } from 'naive-ui'
import { useTabsActiveInView } from '@/utils/useTabsActiveInView'
import type { TabsScrollInst } from '@/utils/useTabsActiveInView'
import { vTabsA11y } from '@/utils/tabsA11y'
import commonFunctions from '../utils/commonFunctions'
import { componentPageWritable } from '../utils/componentWrite'
import { retentionRefusal } from '../utils/packageRetention'
import ChangelogView from './ChangelogView.vue'
import BranchView from './BranchView.vue'
import MrktReleasesOfComponent from './MrktReleasesOfComponent.vue'
import LatestReleasesOfComponent from './LatestReleasesOfComponent.vue'
import FindingsOverTimeChart from './FindingsOverTimeChart.vue'
import DeployedToWidget from './DeployedToWidget.vue'
import DocumentComponentPanel from './DocumentComponentPanel.vue'
import ComplianceDocumentSelect from './ComplianceDocumentSelect.vue'
import UpstreamIngestedMarker from './upstream/UpstreamIngestedMarker.vue'
import { upstreamSourcesAvailable } from '@/utils/upstream'
import { isDocumentComponent } from '@/utils/agentDocumentsView'
import { BranchArchiveResult, chunk, confirmText, keepFailedSelected, rowClickAction, selectableBranch, selectableKeys, summarizeOutcomes, unsentAfter } from '@/utils/branchBulkArchive'
import { DashboardView } from '@/utils/dashboardView'
import FeatureSetParticipation from './FeatureSetParticipation.vue'
import RepositoryPropertiesTable from './RepositoryPropertiesTable.vue'
import { COMPONENT_REPOSITORY_PROPERTIES_QUERY } from '@/utils/propertyPatternQueries'
import ReleasesPerDayChart from './ReleasesPerDayChart.vue'
import Swal from 'sweetalert2'
import { SwalData } from '@/utils/commonFunctions'
import { Link as LinkIcon, Copy, CirclePlus, Trash, Edit, LockOpen, Tool, List, InfoCircle, Clipboard, ExternalLink, Check, X, AlertCircle, Star, Eye, QuestionMark, Calendar, Download, Tags } from '@vicons/tabler'
import { Info20Regular } from '@vicons/fluent'
import { Icon } from '@vicons/utils'
import { BugOutlined } from '@vicons/antd'
import gql from 'graphql-tag'
import graphqlClient from '../utils/graphql'
import constants from '@/utils/constants'
import { InputTriggerEvent } from '../utils/triggerTypes'
import { validateInputTrigger, validateOutputTrigger } from '../utils/triggerValidation'
// Shared "keep a dangling reference visible and removable" builder, so the owner
// picker behaves like the notification channel and team pickers.
import { withGhosts } from '@/utils/channelOptions'
import CelExpressionBuilder from './CelExpressionBuilder.vue'
import ActionGuards from './ActionGuards.vue'
import TeaProfileEditor from './TeaProfileEditor.vue'
import SbomProfileOverrides from './SbomProfileOverrides.vue'
import PackageSettingsEditor from './PackageSettingsEditor.vue'
import DeviceStatementSetupLine from './DeviceStatementSetupLine.vue'
import MedicalDeviceSetupStatus from './MedicalDeviceSetupStatus.vue'
import ComponentSafetyClassPane from './ComponentSafetyClassPane.vue'
import { loadComponentSafetyClasses } from '@/utils/componentSafetyClass'
import ProductSubmissionsPanel from './ProductSubmissionsPanel.vue'
import { regulatoryPackagesAvailable } from '@/utils/packageSettings'
import { submissionsAvailable } from '@/utils/submissions'
import submissionQueries from '@/utils/submissionQueries'
import { FDA_PREMARKET_SWITCH_OFF, fdaPremarketSwitchOf, FdaPremarketSwitchState, submissionsSwitchOffHintShown,
    SUBMISSIONS_SWITCH_OFF_HINT_LEAD, SUBMISSIONS_SWITCH_OFF_HINT_LINK, SUBMISSIONS_SWITCH_OFF_HINT_TAIL } from '@/utils/fdaPremarketSwitch'
import { teaConfirmBeforeMembership, teaMembershipDelta, teaPublicBanner, teaProfilesAvailable } from '@/utils/teaProfile'
import { loadTeaDocument } from '@/utils/teaDocuments'
import { outputEventTypeLabel, outputEventTypeOptionsForEdition, teaConfirmBeforeAutoPublish, TeaEditorView, teaPublicBadgeTitle,
    teaActionNames, teaPublishWiring, teaPublishWiringAdded } from '@/utils/teaOutputEvents'
import ComponentLocks from './ComponentLocks.vue'
import ComponentRevisionConflict from './ComponentRevisionConflict.vue'
import { loadComponentForForm, useComponentRevision, withExpectedRevision } from '@/utils/componentRevision'
import graphqlQueries from '../utils/graphqlQueries'
import { loadComponentDeviceWindow, deviceSaveInput, type DeviceWindowWarning } from '@/utils/componentDeviceWindow'
import {
    COMPONENT_DEVICE_HINT, COMPONENT_FDA_PREMARKET_HINT, DEVICE_FIELD_HELP, ISSUING_AGENCY_HELP, ISSUING_AGENCY_OPTIONS, MEDICAL_DEVICE_SAVED, QUESTION_FDA_PREMARKET, QUESTION_TRACKED_821, SET_UP_MEDICAL_DEVICE, completeSetupOffered,
    deviceClassFromAnswers, deviceProfileDiffers, deviceProfileFormOf, deviceStepWritten, fdaCustomizedLine,
    fdaDefaultsLine, fdaPremarketBaseline, fdaStillOnLine, isCustomized, loadMedicalDeviceSetupStatus,
    medicalDeviceSetupInput, questionIsMedical, setupStepLines, EMPTY_DEVICE_PROFILE,
    type DeviceProfileForm, type SetupStepLine
} from '@/utils/medicalDeviceSetup'
import { EOS_FIELD_LABEL, EOL_FIELD_LABEL } from '@/utils/deviceDateLabels'
import {
    COMPONENT_SAVED, COMPONENT_TOOLTIP, EXPRESSION_HINT, EXPRESSION_PLACEHOLDER, SUPPLIER_HINT, SUPPLIER_PLACEHOLDER,
    UNSUPPORTED_NOTE, UPDATE_COMPONENT_DECLARED_LICENSE, URL_HINT, URL_PLACEHOLDER,
    componentDeclaredLicenseVariables, declaredLicenseDiffers, loadComponentDeclaredLicense,
} from '@/utils/declaredLicense'
import type { DeviceWindowState } from '@/utils/deviceSupportWindowInput'
import { isSchemaDriftError } from '@/utils/graphqlDriftFallback'
import { resolveComponentPageTab, resolveComponentSettingsTab, SETTINGS_DEFAULT_TAB } from '@/utils/componentPageTab'

const updatedComponent: Ref<any> = ref({})
const originalComponent: Ref<any> = ref({})
// TPF-62: the revision the settings form was read at, advanced by this page's own writes of the
// component, and the pending refusal when a save was refused as stale. Destructured so the
// template sees top-level refs (a ref nested in a plain object is not unwrapped there).
const {
    expected: formRevision, conflict: revisionConflict, baseline: revisionBaseline,
    saved: revisionSaved, ownWrite: ownComponentWrite, refused: revisionRefused, force: forceRevision
} = useComponentRevision()

onMounted(async () => {
    await initLoad()
    // After initLoad, so componentData (and therefore isDeviceComponent) is populated.
    deviceClassEdit.value = componentData.value?.deviceClass || 'NONE'
    deviceClassBaseline.value = deviceClassEdit.value
    await loadDeviceWindow()
    // FDAW-164: the FDA premarket switch before the settings modal can open (never throws).
    await loadFdaSwitch()
    // FDAW-18: the setup status, after the window (never throws).
    await loadSetupStatus()
    await loadTeaBanner()
    // Never throws (it catches every read error), so the settings modal below always opens.
    await loadComponentLicense()
    // Never throws: whether this backend serves the manufacturer-assigned safety class.
    await loadSafetyClassSupport()
    // Initialize component settings modal from URL query parameter after data is loaded
    if (route.query.componentSettingsView === 'true') {
        await openComponentSettings()
    }
})

function renderIcon (icon: Component) {
    return () => h(NIcon, null, () => h(icon))
}

function isMain (branch : any) {
    if (branch.name === 'main' || branch.name === 'Base Feature Set') {
        return 2
    } else if (branch.name === 'master') {
        return 1
    } else {
        return 0
    }
}

async function genApiKeyRoutine (type : string, compUuid : string) {
    const swalResult = await Swal.fire({
        title: 'Are you sure?',
        text: 'A new API Key will be generated, any existing integrations with previous API Key (if exist) will stop working.',
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, generate it!',
        cancelButtonText: 'No, cancel it'
    })

    if (swalResult.value) {
        const keyResp = await graphqlClient.mutate({
            mutation: gql`
                mutation setComponentApiKey($componentUuid: ID!) {
                    setComponentApiKey(componentUuid: $componentUuid) {
                        id
                        apiKey
                        authorizationHeader
                    }
                }`,
            variables: {
                componentUuid: compUuid
            },
            fetchPolicy: 'no-cache'
        })
        const newKeyMessage = commonFunctions.getGeneratedApiKeyHTML(keyResp.data.setComponentApiKey)

        Swal.fire({
            title: 'Generated!',
            customClass: {popup: 'swal-wide'},
            // eslint-disable-next-line no-restricted-syntax -- getGeneratedApiKeyHTML: a key id, a secret and a header the server minted, no user text
            html: newKeyMessage,
            icon: 'success'
        })
    } else if (swalResult.dismiss === Swal.DismissReason.cancel) {
        notify('error', 'Cancelled', 'Your existing API Key (if present) is safe')
    }
}

async function loadSecrets (orgUuid: string) {
    const response = await graphqlClient.query({
        query: gql`
            query secrets($orgUuid: ID!) {
                secrets(orgUuid: $orgUuid) {
                    uuid,
                    name
                }
            }`,
        variables: {
            orgUuid
        },
        fetchPolicy: 'no-cache'
    })
    // transform to match options format
    const secrets = response.data.secrets.map((x: any) => {
        return {label: x.name, value: x.uuid}
    })
    return secrets
}

async function populateMissingComponentReleaseIdentifiers () {
    try {
        await graphqlClient.mutate({
            mutation: gql`
                mutation updateComponentReleasesIdentifiers($componentUuid: ID!) {
                    updateComponentReleasesIdentifiers(componentUuid: $componentUuid)
                }`,
            variables: {
                componentUuid: updatedComponent.value.uuid
            }
        })
        notify('info', 'Propagated', `Identifier Data Propagated to Releases`)
    } catch (error) {
        notify('error', 'Error', `Error on Propagating Identifier Data to Releases`)
        console.error(error)
    }
}


const route = useRoute()
const router = useRouter()
const store = useStore()
const notification = useNotification()

async function copyToClipboard (text: string, label = 'uuid') {
    try {
        navigator.clipboard.writeText(text);
        notify('info', 'Copied', `${words.value.componentFirstUpper} ${label} copied: ${text}`)
    } catch (error) {
        console.error(error)
    }
}

const myorg: ComputedRef<any> = computed((): any => store.getters.myorg)
const myview: ComputedRef<DashboardView> = computed((): DashboardView => store.getters.myview)

// The Deployed-to table links versions to the release page.
function openReleaseFromDeployedTo (releaseUuid: string) {
    router.push({ name: 'ReleaseView', params: { uuid: releaseUuid } })
}
const orguuid : Ref<string> = ref('')
if (route.params.orguuid) {
    orguuid.value = route.params.orguuid.toString()
} else {
    orguuid.value = myorg.value
}

const componentUuid: string = route.params.compuuid.toString()

// Upstream sources (ReARM Pro): the marker of a product or component an upstream source ingested,
// shown only behind the edition gate; it reads its own data.
const upstreamMarkerAvailable: ComputedRef<boolean> = computed((): boolean => upstreamSourcesAvailable(store.getters.myuser?.installationType))
const upstreamMarkerOrgAdmin: ComputedRef<boolean> = computed((): boolean =>
    commonFunctions.getUserPermission(orguuid.value, store.getters.myuser).org === 'ADMIN')

// TEA profile (TEA-2): the red banner when the component's effective profile is PUBLIC, read once
// on load and again after the TEA tab saves or removes the override. TEA-13 keeps the whole view
// too: the PUBLIC badge on TEA_PUBLISH actions reads it.
const teaBanner: Ref<string | null> = ref(null)
const teaView: Ref<TeaEditorView | null> = ref(null)
const teaPerspectiveOptions = computed(() => ((updatedComponent.value?.perspectiveDetails
    ?? componentData.value?.perspectiveDetails) || [])
    .filter((p: any) => p.type === 'PERSPECTIVE')
    .map((p: any) => ({ label: p.name, value: p.uuid })))

/** The perspective names the TEA texts read, by uuid. */
function teaPerspectiveNames (): Record<string, string> {
    const names: Record<string, string> = {}
    for (const o of teaPerspectiveOptions.value) names[o.value] = o.label
    return names
}

// The TEA and package editors of the TEA tab (TEA-30): an override change beside them reloads
// their SBOM profile catalogs only, so an unsaved edit of their forms survives (design 3.3.4, D15).
const teaEditor = ref<any>(null)
const packageEditor = ref<any>(null)
function reloadSbomConsumers () {
    teaEditor.value?.reloadCatalog()
    packageEditor.value?.reloadCatalog()
}

async function loadTeaBanner () {
    if (!teaProfilesAvailable(myUser.installationType)) {
        teaBanner.value = null
        teaView.value = null
        return
    }
    try {
        const resp: any = await loadTeaDocument(graphqlClient, {
            query: graphqlQueries.TeaProfileEditorViewGql,
            variables: { org: orguuid.value, scope: 'COMPONENT', object: componentUuid },
            fetchPolicy: 'no-cache',
        })
        teaBanner.value = teaPublicBanner(resp.data.teaProfileEditorView, teaPerspectiveNames())
        teaView.value = resp.data.teaProfileEditorView ?? null
    } catch (err: any) {
        // The banner is advisory; the TEA tab reports a failed read itself.
        console.error(err)
        teaBanner.value = null
        teaView.value = null
    }
}

// TEA-13: the PUBLIC badge on a TEA_PUBLISH action row, or null. Advisory; the save-time
// confirmation reads fresh (confirmTeaPublishWiring).
function teaActionBadgeTitle (row: any): string | null {
    if (row?.type !== 'TEA_PUBLISH') return null
    return teaPublicBadgeTitle(teaView.value, teaPerspectiveNames(), words.value.component)
}

// The staged TEA publish wiring (design 3.5), for the policy rule header badge of the ref editor.
const teaStagedWiring = computed((): string[] => teaPublishWiring(updatedComponent.value,
    policyGlobalInputEvents.value, policyGlobalOutputEvents.value))

function teaPolicyRuleBadgeTitle (ruleUuid: string): string | null {
    if (!teaStagedWiring.value.some(p => p.startsWith('policy:' + ruleUuid + ':'))) return null
    return teaPublicBadgeTitle(teaView.value, teaPerspectiveNames(), words.value.component)
}

// A board's document series (task 36d0549e): shown as its rounds, without the software panels.
const isDocument = computed<boolean>(() => isDocumentComponent(componentData.value))
const baseBranchUuid = computed<string | null>(() =>
    branches.value?.find((b: any) => b.type === 'BASE')?.uuid ?? branches.value?.[0]?.uuid ?? null)

const componentData: ComputedRef<any> = computed((): any => {
    return store.getters.componentById(componentUuid)
})

const isComponent : Ref<boolean> = ref(true)

// ---- Device support window (D7) ---------------------------------------------------------
// Declared on the PRODUCT COMPONENT, inherited by every release, optionally overridden per
// shipment. Read through its own document rather than COMPONENT_FULL_DATA: that fragment is
// the updateComponent MUTATION RESPONSE, and CE declares medicalProfile without this subfield,
// so folding it in would invalidate the whole mutation and break EVERY component save there.
const deviceWindow = reactive<DeviceWindowState>({ eos: null, eol: null })
const deviceWindowBaseline = reactive<DeviceWindowState>({ eos: null, eol: null })
const deviceWindowSupported: Ref<boolean> = ref(false)
const deviceWindowError: Ref<string | null> = ref(null)
/** FDAW-3, B3: what is unusual about the STORED dates, as the server derives it on read. */
const deviceWindowWarnings: Ref<DeviceWindowWarning[]> = ref([])
/** FDAW-3, B8: the Device tab's one Save, class and window together. */
const savingDevice: Ref<boolean> = ref(false)

const deviceClassEdit: Ref<string> = ref('NONE')
const deviceClassBaseline: Ref<string> = ref('NONE')

/**
 * Only a device declares one; the server rejects the write otherwise.
 *
 * Reads the DRAFT class (FDAW-3, B8): picking a class reveals the pickers, so the class and its
 * dates go in one Save. The server applies deviceClass before the window patch inside one
 * updateComponent, so the combined input is valid; a draft of NONE hides the pickers and the
 * save sends the class alone, which retracts the window server-side.
 */
const isDeviceComponent: ComputedRef<boolean> = computed((): boolean =>
    !!deviceClassEdit.value && deviceClassEdit.value !== 'NONE')

/** FDAW-18, question 1: Yes keeps the 821 answer, No is NONE. */
function setIsDevice (isDevice: boolean): void {
    deviceClassEdit.value = deviceClassFromAnswers(isDevice, isDevice && deviceClassEdit.value === 'MEDICAL_TRACKED')
}

function setTracked (tracked: boolean): void {
    deviceClassEdit.value = deviceClassFromAnswers(true, tracked)
}

/** FDAW-18, F-6: the UDI fields as edited, and as last read with the window. */
const deviceProfile = reactive<DeviceProfileForm>({ ...EMPTY_DEVICE_PROFILE })
const deviceProfileBaseline = reactive<DeviceProfileForm>({ ...EMPTY_DEVICE_PROFILE })
const deviceProfileDirty: ComputedRef<boolean> = computed((): boolean =>
    deviceProfileDiffers(deviceProfile, deviceProfileBaseline))

/**
 * FDAW-18: the setup status (the organization steps, the product's row, the caller's pending steps).
 * Answered only by a Pro backend that serves the setup; anything else hides the FDA half, and the tab's
 * Save falls back to FDAW-3's updateComponent.
 */
const setupStatus: Ref<any> = ref(null)
/**
 * FDAW-164 3.11: the FDA premarket (preview) switch as the component's caller may read it (the child field of
 * the component's regulatory kinds read). All false until loaded and on an error: the FDA half, the product
 * Submissions tab and the settings' Regulatory tab show only while it is offered.
 */
const fdaSwitch: Ref<FdaPremarketSwitchState> = ref({ ...FDA_PREMARKET_SWITCH_OFF })
async function loadFdaSwitch (): Promise<void> {
    fdaSwitch.value = { ...FDA_PREMARKET_SWITCH_OFF }
    if (!componentUuid || !regulatoryPackagesAvailable(myUser.installationType)) return
    try {
        const resp: any = await graphqlClient.query({ query: submissionQueries.ComponentRegulatoryPackageKindsGql,
            variables: { componentUuid }, fetchPolicy: 'no-cache' })
        fdaSwitch.value = fdaPremarketSwitchOf(resp?.data?.component?.fdaPremarketSwitch)
    } catch (e: any) {
        console.warn('Failed to read the FDA premarket switch of the component', e)
        fdaSwitch.value = { ...FDA_PREMARKET_SWITCH_OFF }
    }
}
const setupSupported: Ref<boolean> = ref(false)
const fdaPremarketEdit: Ref<'ENABLED' | 'DISABLED'> = ref('ENABLED')
const fdaPremarketBaselineValue: Ref<'ENABLED' | 'DISABLED'> = ref('ENABLED')
/** The steps the last save could not make, with the server's sentence each. */
const setupStepNotes: Ref<SetupStepLine[]> = ref([])
const fdaHalfShown: ComputedRef<boolean> = computed((): boolean =>
    setupSupported.value && regulatoryPackagesAvailable(myUser.installationType) && fdaSwitch.value.offered)
const hasFdaChanges: ComputedRef<boolean> = computed((): boolean =>
    fdaHalfShown.value && fdaPremarketEdit.value !== fdaPremarketBaselineValue.value)
/** F-1, F-10: the bar offers "Complete setup" for the caller's own pending steps, with no edit held. */
const canCompleteSetup: ComputedRef<boolean> = computed((): boolean => fdaHalfShown.value
    && completeSetupOffered(setupStatus.value, { isDevice: isDeviceComponent.value, fdaPremarket: fdaPremarketEdit.value }))
const fdaCustomized: ComputedRef<boolean> = computed((): boolean =>
    isCustomized(setupStatus.value?.productPackage, setupStatus.value?.orgPackageProfile))

function takeSetupStatus (status: any): void {
    setupStatus.value = status
    fdaPremarketBaselineValue.value = fdaPremarketBaseline(status)
    fdaPremarketEdit.value = fdaPremarketBaselineValue.value
}

async function loadSetupStatus (): Promise<void> {
    if (!componentUuid) return
    try {
        const r = await loadMedicalDeviceSetupStatus(graphqlClient as any, componentUuid)
        setupSupported.value = r.supported
        takeSetupStatus(r.status)
    } catch (e: any) {
        // A failed read hides the FDA half; the device half still saves (the window panel's rule).
        setupSupported.value = false
        takeSetupStatus(null)
    }
}


const deviceWindowDirty: ComputedRef<boolean> = computed((): boolean =>
    deviceWindow.eos !== deviceWindowBaseline.eos || deviceWindow.eol !== deviceWindowBaseline.eol)

// The manufacturer-assigned safety class pane: its own capability only (the backend serving the
// field), on any component or product that is not a document.
const safetyClassSupported: Ref<boolean> = ref(false)

async function loadSafetyClassSupport (): Promise<void> {
    if (!componentUuid) return
    try {
        safetyClassSupported.value = (await loadComponentSafetyClasses(graphqlClient as any, componentUuid)).supported
    } catch (e: any) {
        safetyClassSupported.value = false
    }
}

async function loadDeviceWindow (): Promise<void> {
    if (!componentUuid) return
    try {
        const r = await loadComponentDeviceWindow(graphqlClient as any, componentUuid)
        deviceWindowSupported.value = r.supported
        deviceWindow.eos = r.window.eos
        deviceWindow.eol = r.window.eol
        deviceWindowBaseline.eos = r.window.eos
        deviceWindowBaseline.eol = r.window.eol
        deviceWindowWarnings.value = r.warnings
        Object.assign(deviceProfile, deviceProfileFormOf(r.profile))
        Object.assign(deviceProfileBaseline, deviceProfileFormOf(r.profile))
    } catch (e: any) {
        // A real failure hides the panel rather than showing an empty editable one: an operator
        // must never be able to "declare" a window against a backend we could not read.
        deviceWindowSupported.value = false
        deviceWindowWarnings.value = []
    }
}

/**
 * Everything a Device save touched, re-read, and the close guard's snapshot taken again
 * (FDAW-3, B8). The save rewrote the component row, so the form (initLoad), the class, the
 * window and its warning, and the licence block that reads that row are read fresh; then
 * originalComponent is refreshed exactly as the core save does, so hasComponentChanges() is
 * false and closing the modal asks nothing. Without that last line the close guard compared
 * the pre-save snapshot with the re-read form and prompted "Unsaved Changes" over nothing.
 * loadComponentLicense never throws. Also the revision-refusal reload (reloadComponentForm).
 */
async function refreshAfterDeviceSave (): Promise<void> {
    await initLoad()
    deviceClassBaseline.value = componentData.value?.deviceClass || 'NONE'
    deviceClassEdit.value = deviceClassBaseline.value
    await loadDeviceWindow()
    await loadSetupStatus()
    await loadComponentLicense()
    originalComponent.value = commonFunctions.deepCopy(updatedComponent.value)
}

/**
 * The declared licence and supplier (SCORE-42, design ADR-3). Inline rather than a composable:
 * the view is routed per component uuid (componentUuid is fixed for the instance), so no
 * navigation reset or request fence is needed, unlike the release page.
 */
const componentLicense = reactive({ expression: '', url: '', supplier: '' })
/** What the server last confirmed; refreshed from the mutation response. */
const componentLicenseBaseline = reactive({ expression: '', url: '', supplier: '' })
const componentLicenseLoaded: Ref<boolean> = ref(false)
const savingComponentLicense: Ref<boolean> = ref(false)
const componentLicenseError: Ref<string | null> = ref(null)
const declaredLicenseSupported: ComputedRef<boolean> = computed((): boolean =>
    store.state.declaredLicenseSupported !== false)

function takeComponentLicense (expression: string, url: string, supplier: string): void {
    componentLicense.expression = expression
    componentLicense.url = url
    componentLicense.supplier = supplier
    componentLicenseBaseline.expression = expression
    componentLicenseBaseline.url = url
    componentLicenseBaseline.supplier = supplier
}

async function loadComponentLicense (): Promise<void> {
    if (!componentUuid) return
    try {
        const r = await loadComponentDeclaredLicense(graphqlClient as any, componentUuid)
        if (!r.supported) {
            // Schema drift: the server cannot answer. Latched for the session on every surface.
            store.commit('SET_DECLARED_LICENSE_SUPPORTED', false)
            componentLicenseLoaded.value = false
            return
        }
        takeComponentLicense(r.expression, r.url, r.supplier)
        componentLicenseError.value = null
        componentLicenseLoaded.value = true
    } catch (e: any) {
        // A failed read is not an unsupported server: hide the block, write nothing, say nothing
        // (the device window's rule). Never rethrown, so onMounted reaches the settings modal.
        componentLicenseLoaded.value = false
        componentLicenseError.value = null
    }
}

async function saveComponentLicense (): Promise<void> {
    // name is REQUIRED: UpdateComponentInput.name is String!.
    const variables = componentDeclaredLicenseVariables(componentUuid,
        componentData.value?.name || updatedComponent.value?.name, componentLicense, componentLicenseBaseline)
    if (!variables) return
    savingComponentLicense.value = true
    componentLicenseError.value = null
    try {
        const resp: any = await graphqlClient.mutate({
            mutation: UPDATE_COMPONENT_DECLARED_LICENSE,
            variables,
            fetchPolicy: 'no-cache'
        })
        // The canonical form, and the URL the server cleared with the expression.
        const saved = resp?.data?.updateComponent
        // The save wrote the component row, which adds one to its revision (TPF-61): count it as this page's own
        // write, or the next settings, device-class or window save would be refused as stale (TPF-62).
        ownComponentWrite()
        takeComponentLicense(saved?.licenseExpression || '', saved?.licenseUrl || '', saved?.supplierName || '')
        notify('success', 'Saved', COMPONENT_SAVED)
    } catch (e: any) {
        componentLicenseError.value = commonFunctions.extractGraphQLErrorMessage(e)
    } finally {
        savingComponentLicense.value = false
    }
}

/** Whether the Medical device tab holds an unsaved device draft: the class, the dates or the UDI fields. */
const hasDeviceChanges: ComputedRef<boolean> = computed((): boolean =>
    deviceClassEdit.value !== deviceClassBaseline.value || deviceWindowDirty.value || deviceProfileDirty.value)

/** Discard the Device tab's draft: back to what the server last confirmed. */
function resetDevice (): void {
    deviceClassEdit.value = deviceClassBaseline.value
    deviceWindow.eos = deviceWindowBaseline.eos
    deviceWindow.eol = deviceWindowBaseline.eol
    Object.assign(deviceProfile, deviceProfileBaseline)
    fdaPremarketEdit.value = fdaPremarketBaselineValue.value
    deviceWindowError.value = null
}

/**
 * The Device tab's one Save (FDAW-3, B8): class and window in ONE updateComponent, then a
 * re-read of everything the save touched. Going back to NONE retracts the window server-side,
 * so the window is RE-READ rather than assumed to have survived.
 */
async function saveDevice (): Promise<void> {
    await submitDevice(formRevision.value)
}

async function submitDevice (expected: number | null): Promise<void> {
    if (!setupSupported.value) {
        await submitDeviceComponentOnly(expected)
        return
    }
    // FDAW-18: one setUpMedicalDevice; the server writes each step the caller clears and names the rest.
    const setup = withExpectedRevision(medicalDeviceSetupInput({
        deviceClass: deviceClassEdit.value, deviceClassBaseline: deviceClassBaseline.value,
        window: deviceWindow, windowBaseline: deviceWindowBaseline,
        profile: deviceProfile, profileBaseline: deviceProfileBaseline,
        fdaShown: fdaHalfShown.value, fdaPremarket: fdaPremarketEdit.value,
        productPackage: setupStatus.value?.productPackage, orgPackageProfile: setupStatus.value?.orgPackageProfile ?? null
    }), expected)
    savingDevice.value = true
    deviceWindowError.value = null
    try {
        const resp: any = await graphqlClient.mutate({
            mutation: SET_UP_MEDICAL_DEVICE,
            variables: { component: componentUuid, setup },
            fetchPolicy: 'no-cache'
        })
        const result = resp?.data?.setUpMedicalDevice
        // F-4: count the write of the component row only when this save made one; an UNCHANGED device
        // step left the row as it was, and counting it would refuse the next save as stale.
        if (deviceStepWritten(result)) {
            revisionSaved(expected)
        }
        await refreshAfterDeviceSave()
        setupStepNotes.value = setupStepLines(result)
        const warnings: DeviceWindowWarning[] = Array.isArray(result?.warnings) ? result.warnings : []
        if (warnings.length) {
            notify('warning', 'Saved with a warning', warnings.map((w: DeviceWindowWarning) => w.message).join(' '))
        } else {
            notify('success', 'Saved', MEDICAL_DEVICE_SAVED)
        }
    } catch (e: any) {
        // extractGraphQLErrorMessage, not parseGraphQLError: the latter never unwraps
        // graphQLErrors[], so under Apollo's CombinedGraphQLErrors the SERVER's text -- the
        // device-class refusal the walkthrough quotes -- would never reach the panel.
        // A stale-revision refusal shows the panel instead, and keeps the draft as the user set
        // it, so Force resends it.
        if (revisionRefused(e, (rev) => submitDevice(rev))) return
        deviceWindowError.value = commonFunctions.extractGraphQLErrorMessage(e)
    } finally {
        savingDevice.value = false
    }
}

/** FDAW-3's save, where the setup is not served (CE): class and window in ONE updateComponent. */
async function submitDeviceComponentOnly (expected: number | null): Promise<void> {
    // name is REQUIRED: UpdateComponentInput.name is String!, so a {uuid, window} partial is
    // rejected at variable coercion before the resolver runs.
    const input = deviceSaveInput(componentUuid, componentData.value?.name || updatedComponent.value?.name,
        deviceClassEdit.value, deviceClassBaseline.value, deviceWindow, deviceWindowBaseline)
    if (!input) return
    savingDevice.value = true
    deviceWindowError.value = null
    try {
        // The mutation document does not select the window back (COMPONENT_FULL_DATA, for the CE
        // reason above): the warning is read back by refreshAfterDeviceSave instead.
        await graphqlClient.mutate({
            mutation: graphqlQueries.ComponentMutate,
            variables: { component: withExpectedRevision(input, expected) },
            fetchPolicy: 'no-cache'
        })
        revisionSaved(expected)
        await refreshAfterDeviceSave()
        if (deviceWindowWarnings.value.length) {
            notify('warning', 'Saved with a warning',
                deviceWindowWarnings.value.map((w: DeviceWindowWarning) => w.message).join(' '))
        } else {
            notify('success', 'Saved', 'Device settings saved')
        }
    } catch (e: any) {
        if (revisionRefused(e, (rev) => submitDeviceComponentOnly(rev))) return
        deviceWindowError.value = commonFunctions.extractGraphQLErrorMessage(e)
    } finally {
        savingDevice.value = false
    }
}

const myUser = store.getters.myuser
const myPerspective: ComputedRef<string> = computed((): string => store.getters.myperspective)

// Component Kind, and the Helm authentication fields it unlocks, are Pro
// features: available on every Pro installation type (SAAS, DEMO,
// MANAGED_SERVICE) and absent only on OSS.
const supportsComponentKind : boolean = myUser?.installationType !== 'OSS'

const isAdmin : boolean = commonFunctions.isAdmin(orguuid.value, myUser)

// FDAW-256: the hint above the tabs while the organization's switch hides Submissions (administrators only).
const submissionsSwitchOffHint: ComputedRef<boolean> = computed(() => submissionsSwitchOffHintShown(fdaSwitch.value,
    { isProduct: componentData.value?.type === 'PRODUCT', isOrgAdmin: isAdmin, installationType: myUser.installationType }))
const orgRegulatoryRoute = computed(() => ({ name: 'OrgSettings', params: { orguuid: orguuid.value },
    query: { tab: 'adminSettings', adminTab: 'regulatory' } }))
const isWritable : ComputedRef<boolean> = computed((): boolean => componentPageWritable(myUser?.permissions?.permissions, orguuid.value, myPerspective.value, componentUuid))

// Org-wide READ_ONLY or above gates the "Effective policy:" deep-link
// to Org Settings. Users without org-scoped read access wouldn't be
// able to see the policy detail page anyway, so the link would just
// land on an empty / 403 view.
const canViewOrgPolicies : ComputedRef<boolean> = computed((): boolean => {
    const userPermission = commonFunctions.getUserPermission(orguuid.value, myUser)
    return ['READ_ONLY', 'READ_WRITE', 'ADMIN'].includes(userPermission.org)
})

function policyLink (policyUuid: string): string {
    return `/orgSettings/${orguuid.value}?tab=policies&policyTab=approvalPoliciesInner&policy=${policyUuid}`
}

const words: Ref<any> = ref({})

const genApiKey = function (type : string) {
    genApiKeyRoutine(type, componentUuid)
}

const ciIntegrations: Ref<any[]> = ref([])
// INTEGRATION_TRIGGER picker — exclude GitHub integrations whose ONLY
// capability is PR_VALIDATE, since those App credentials are reserved
// for the EXTERNAL_VALIDATION event type (posting check-runs back to
// GitHub) and shouldn't show up as workflow-dispatch targets.
const ciIntegrationsForSelect: ComputedRef<any[]> = computed((): any => {
    return ciIntegrations.value
        .filter((x: any) => {
            if (x.type !== 'GITHUB') return true
            const caps: string[] = x.capabilities || []
            return caps.length === 0 || caps.includes('WORKFLOW_DISPATCH')
        })
        .map((x: any) => {return {label: x.note, value: x.uuid}})
})
// EXTERNAL_VALIDATION picker — GitHub integrations with the PR_VALIDATE
// capability are the only valid targets for posting check-runs / PR
// comments back to GitHub.
const validationIntegrationsForSelect: ComputedRef<any[]> = computed((): any => {
    return ciIntegrations.value
        .filter((x: any) => x.type === 'GITHUB' && (x.capabilities || []).includes('PR_VALIDATE'))
        .map((x: any) => {return {label: x.note, value: x.uuid}})
})
const selectedCiIntegration: ComputedRef<any> = computed((): any => {
    return ciIntegrations.value.find((x: any) => x.uuid === outputTrigger.value.integration)
})

const showCloneBranchModal : Ref<boolean> = ref(false)
const showComponentChangelogModal : Ref<boolean> = ref(false)
const showFeatureSetParticipationModal : Ref<boolean> = ref(false)

// The properties of the component's repository, read-only here; read again on every open (no cache), so a clear on
// the repository page or a CI write shows at the next open.
const showRepositoryPropertiesModal : Ref<boolean> = ref(false)
const repositoryProperties : Ref<any[] | null> = ref(null)
const repositoryPropertiesName : Ref<string> = ref('')
const repositoryPropertiesLoaded : Ref<boolean> = ref(false)
const repositoryPropertiesError : Ref<string> = ref('')
async function openRepositoryPropertiesModal () {
    repositoryPropertiesLoaded.value = false
    repositoryPropertiesError.value = ''
    showRepositoryPropertiesModal.value = true
    try {
        const resp = await graphqlClient.query({
            query: COMPONENT_REPOSITORY_PROPERTIES_QUERY,
            variables: { componentUuid: componentUuid },
            fetchPolicy: 'no-cache'
        })
        const comp = resp.data.component
        repositoryProperties.value = comp ? comp.properties : null
        repositoryPropertiesName.value = comp?.vcsRepositoryDetails?.name || ''
        repositoryPropertiesLoaded.value = true
    } catch (err: any) {
        repositoryPropertiesError.value = commonFunctions.extractGraphQLErrorMessage(err)
    }
}
const showAddBranchModal : Ref<boolean> = ref(false)
const showComponentSettingsModal: Ref<boolean> = ref(false)
const showBulkLifecycleModal : Ref<boolean> = ref(false)
const bulkLifecycleTarget : Ref<string | null> = ref(null)
const bulkLifecycleProcessing : Ref<boolean> = ref(false)

// Bulk-target dropdown is restricted to lifecycles strictly past
// GENERAL_AVAILABILITY (= "Shipped") via ordinal comparison so the rule
// survives any future CLE-driven enum additions without code changes.
const bulkLifecycleTargetOptions = computed(() => {
    const opts = constants.LifecycleOptions
    const gaIdx = opts.findIndex((lo: any) => lo.key === 'GENERAL_AVAILABILITY')
    if (gaIdx < 0) return []
    return opts.slice(gaIdx + 1).map((lo: any) => ({ label: lo.label, value: lo.key }))
})

const effectiveLifecycleLabel = computed((): string => {
    const k = (componentData.value as any)?.effectiveLifecycle
    if (!k) return ''
    const opt = constants.LifecycleOptions.find((lo: any) => lo.key === k)
    return opt ? opt.label : k
})

const effectiveLifecycleTagType = computed((): string => {
    // Past-GA states colour-coded warning/error so the timeline stage is
    // visually distinct from the green "Shipped" state. Pre-GA / null fall
    // back to the default neutral tag.
    const k = (componentData.value as any)?.effectiveLifecycle
    if (!k) return 'default'
    if (k === 'GENERAL_AVAILABILITY') return 'success'
    if (k === 'END_OF_LIFE') return 'error'
    if (k === 'END_OF_SUPPORT' || k === 'END_OF_DISTRIBUTION' || k === 'END_OF_MARKETING') return 'warning'
    return 'default'
})

async function runBulkLifecycle () {
    if (!bulkLifecycleTarget.value || !componentData.value?.uuid) return
    bulkLifecycleProcessing.value = true
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation bulkUpdateComponentReleaseLifecycle($componentUuid: ID!, $targetLifecycle: ReleaseLifecycleEnum!) {
                    bulkUpdateComponentReleaseLifecycle(componentUuid: $componentUuid, targetLifecycle: $targetLifecycle) {
                        releasesBumped
                        releaseUuids
                    }
                }`,
            variables: {
                componentUuid: componentData.value.uuid,
                targetLifecycle: bulkLifecycleTarget.value
            }
        })
        const result = response.data?.bulkUpdateComponentReleaseLifecycle
        notify('success', 'Lifecycle advanced',
            (result?.releasesBumped || 0) + ' release(s) moved to ' +
            (constants.LifecycleOptions.find((lo: any) => lo.key === bulkLifecycleTarget.value)?.label || bulkLifecycleTarget.value))
        showBulkLifecycleModal.value = false
        bulkLifecycleTarget.value = null
        // Refresh component data so the effectiveLifecycle badge reflects
        // the new state without a manual page reload.
        await store.dispatch('fetchComponent', componentData.value.uuid)
        componentData.value = commonFunctions.deepCopy(updatedComponent.value)
    } catch (err: any) {
        notify('error', 'Bulk lifecycle update failed',
            commonFunctions.parseGraphQLError(err.message || String(err)))
    } finally {
        bulkLifecycleProcessing.value = false
    }
}

async function exportComponentCle () {
    if (!componentData.value?.uuid) return
    try {
        const response = await graphqlClient.query({
            query: gql`
                query exportComponentCleManual($componentUuid: ID!) {
                    exportComponentCleManual(componentUuid: $componentUuid)
                }`,
            variables: { componentUuid: componentData.value.uuid },
            fetchPolicy: 'no-cache'
        })
        const json = response.data?.exportComponentCleManual
        if (!json) {
            notify('warning', 'Empty CLE', 'No lifecycle events recorded for this component yet.')
            return
        }
        const blob = new Blob([json], { type: 'application/json' })
        const url = URL.createObjectURL(blob)
        const a = document.createElement('a')
        a.href = url
        a.download = (componentData.value.name || 'component') + '.cle.json'
        document.body.appendChild(a)
        a.click()
        document.body.removeChild(a)
        URL.revokeObjectURL(url)
    } catch (err: any) {
        notify('error', 'CLE export failed',
            commonFunctions.parseGraphQLError(err.message || String(err)))
    }
}

// componentSettingsView route param is handled in onMounted after data is loaded
// The settings modal's pane; ?componentSettingsTab= picks it on open (resolveComponentSettingsTab).
const componentSettingsTab = ref<string>(SETTINGS_DEFAULT_TAB)
/** The settings panes this page shows, by name: the v-if of each n-tab-pane of the settings modal. */
function visibleSettingsTabs (): string[] {
    const pro = myUser.installationType !== 'OSS'
    return [SETTINGS_DEFAULT_TAB, 'licenseSupplier',
        ...(deviceWindowSupported.value ? ['device'] : []),
        ...(safetyClassSupported.value && !isDocument.value ? ['safetyClass'] : []),
        ...(teaProfilesAvailable(myUser.installationType) ? ['tea', 'sbomProfiles'] : []),
        ...(regulatoryPackagesAvailable(myUser.installationType) && fdaSwitch.value.offered ? ['regulatory'] : []),
        ...(pro && !isDocument.value ? ['outputTriggers', 'Input Events'] : []),
        ...(pro ? ['locks', 'actionGuards'] : []),
        ...(isAdmin && pro ? ['Admin Settings'] : [])]
}
const showCreateOutputTriggerModal: Ref<boolean> = ref(false)
const showCreateInputTriggerModal: Ref<boolean> = ref(false)
const branchRouteId = route.params.branchuuid ? route.params.branchuuid.toString() : ''
const routePrnumber = route.params.prnumber ? route.params.prnumber.toString() : ''
const selectedBranchUuid : Ref<string> = ref(branchRouteId)
// TPF-78: the selection mode of the Branches / Feature Sets and Tags tables ("Archive selected").
const bulkArchiveMode = ref(false)
const checkedBranchKeys = ref<string[]>([])
const checkedTagKeys = ref<string[]>([])
const bulkArchiveRunning = ref(false)
// An explicit ?tab= wins; a branch or feature-set link (a :branchuuid with no
// tab) opens Branches / Feature Sets; a plain component link opens Latest.
const selectedTab: Ref<string> = ref(resolveComponentPageTab({
    queryTab: route.query.tab,
    branchUuid: branchRouteId,
    // Cached on a revisit; initLoad re-resolves once the branch list is fetched.
    branchType: branchRouteId ? store.getters.branchById(branchRouteId)?.type : undefined,
    isComponent: store.getters.componentById(componentUuid)?.type !== 'PRODUCT'
}))
// Bumped after branch list changes so the Latest tab refetches.
const latestRefreshToken = ref(0)
// The Latest and Submissions tabs take the page's width: no branch pane beside them (TEA-30).
const wideTab = computed(() => selectedTab.value === 'latest' || selectedTab.value === 'submissions')

// FDAW-409: the settings modal's strip and the page strip keep a deep-linked or late tab in view once they have their
// final width (FDAW-362 round 3). The modal's value source also reads its show flag, so each opening arms it again.
const settingsTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(settingsTabsRef, () => [showComponentSettingsModal.value, componentSettingsTab.value])
const componentTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(componentTabsRef, selectedTab)
const branchCollapseState: Ref<any> = ref({})
const selectedPullRequest: Ref<string> = routePrnumber !== '' ? ref(branchRouteId + '-pr-' + routePrnumber) : ref('')
branchCollapseState.value['branchCollapse' + branchRouteId] = true
const resourceGroups: ComputedRef<any> = computed((): any => {
    const storeApps = store.getters.allResourceGroups
    return storeApps.map((a: any) => {
        return {
            label: a.name,
            value: a.uuid
        }
    })
})

const approvalPolicies : Ref<any[]> = ref([])

// Snapshot of the resolved approval policy for this component:
// per-component reference vs inherited from a Global Approval Policy
// rule vs none. Used to render the provenance card in the Core
// Settings tab. Refetched after a save so a freshly-saved per-component
// reference is reflected immediately.
const effectiveApprovalPolicy : Ref<any> = ref(null)
const provenanceClass = computed(() => {
    if (!effectiveApprovalPolicy.value) return ''
    if (effectiveApprovalPolicy.value.source === 'NONE') return 'provenance-none'
    if (effectiveApprovalPolicy.value.perComponentPolicyArchived) return 'provenance-warn-bg'
    return 'provenance-ok'
})

async function fetchEffectiveApprovalPolicy () {
    if (myUser.installationType === 'OSS' || !componentData.value?.uuid) {
        effectiveApprovalPolicy.value = null
        return
    }
    try {
        effectiveApprovalPolicy.value = await store.dispatch('fetchEffectiveApprovalPolicy', componentData.value.uuid)
    } catch (err) {
        console.error(err)
        effectiveApprovalPolicy.value = null
    }
}

async function fetchApprovalPolicies () {
    if (myUser.installationType !== 'OSS') {
        const response = await graphqlClient.query({
            query: gql`
                query approvalPoliciesOfOrg($orgUuid: ID!) {
                    approvalPoliciesOfOrg(orgUuid: $orgUuid) {
                        uuid
                        policyName
                    }
                }`,
            variables: {
                'orgUuid': orguuid.value
            },
            fetchPolicy: 'no-cache'
        })
        approvalPolicies.value = response.data.approvalPoliciesOfOrg.map((ap: any) => {
            return {
                label: ap.policyName,
                value: ap.uuid
            }
        })
    }
}

const openComponentSettings = async function() {
    await fetchApprovalPolicies()
    await fetchEffectiveApprovalPolicy()
    // Durable ownership (Phase 4 UI): load the owner picker's team list + the
    // computed ownership status when the settings panel opens.
    //
    // AWAIT both option lists FIRST. loadOwnership pre-selects the stored owner
    // only if it resolves to an option, so racing these would leave a perfectly
    // valid owner unselected whenever the ownership query happened to win. Users
    // are in here too: they are otherwise loaded fire-and-forget from initLoad,
    // which is the same race one field over for a USER-typed owner.
    // loadUserGroups swallows its own errors; loadUsers does not, and a rejection
    // here would abort openComponentSettings before it ever shows the modal. A
    // failed lookup must cost one empty picker, not the whole settings panel.
    await Promise.all([loadUserGroups(), loadUsers().catch(() => {})])
    await loadOwnership()
    originalComponent.value = commonFunctions.deepCopy(updatedComponent.value)
    componentSettingsTab.value = resolveComponentSettingsTab(route.query.componentSettingsTab, visibleSettingsTabs())
    showComponentSettingsModal.value = true
    // A deep-linked pane loads what a switch to it would.
    if (componentSettingsTab.value !== SETTINGS_DEFAULT_TAB) await handleTabSwitch(componentSettingsTab.value)
    
    // Update URL without triggering Vue Router navigation
    const newQuery = new URLSearchParams(window.location.search)
    newQuery.set('componentSettingsView', 'true')
    const newUrl = `${window.location.pathname}?${newQuery.toString()}`
    window.history.replaceState({}, '', newUrl)
}

const hasComponentChanges = function() {
    return JSON.stringify(originalComponent.value) !== JSON.stringify(updatedComponent.value)
        || stagedOwnerChange.value !== 'none'
}

const handleComponentSettingsClose = async function(show: boolean) {
    // FDAW-18: real edits only; a pending "Complete setup" is not an unsaved change.
    if (!show && (hasComponentChanges() || hasTriggerChanges.value || hasDeviceChanges.value || hasFdaChanges.value)) {
        const confirmed = await commonFunctions.confirmUnsavedChanges()
        if (!confirmed) {
            // Prevent closing by setting it back to true
            showComponentSettingsModal.value = true
            return
        }

        // Revert changes
        updatedComponent.value = commonFunctions.deepCopy(originalComponent.value)
        resetOwnerDraft()
        if (hasTriggerChanges.value) {
            resetTriggers()
        }
        resetDevice()
    }
    
    if (!show) {
        // A refusal belongs to the edit being closed; the form revision stays.
        revisionConflict.value = null
        // Remove componentSettingsView parameter from URL without triggering Vue Router navigation
        const newQuery = new URLSearchParams(window.location.search)
        newQuery.delete('componentSettingsView')
        newQuery.delete('componentSettingsTab')
        const newUrl = newQuery.toString() ? `${window.location.pathname}?${newQuery.toString()}` : window.location.pathname
        window.history.replaceState({}, '', newUrl)
    }
}

// Perspectives management
const orgPerspectives: Ref<any[]> = ref([])
const selectedPerspectives: Ref<string[]> = ref([])
const originalPerspectives: Ref<string[]> = ref([])

const perspectiveOptions: ComputedRef<any[]> = computed(() => {
    return orgPerspectives.value.filter((p: any) => p.type === 'PERSPECTIVE').map((p: any) => {
        return {
            label: p.name,
            value: p.uuid
        }
    })
})

const hasPerspectiveChanges: ComputedRef<boolean> = computed(() => {
    if (selectedPerspectives.value.length !== originalPerspectives.value.length) return true
    const sorted1 = [...selectedPerspectives.value].sort()
    const sorted2 = [...originalPerspectives.value].sort()
    return !sorted1.every((val, index) => val === sorted2[index])
})

const hasTriggerChanges: ComputedRef<boolean> = computed((): boolean => {
    if (!updatedComponent.value || !componentData.value) return false
    
    // Check output triggers changes
    const outputTriggersChanged = commonFunctions.stableStringify(updatedComponent.value.outputTriggers) !== 
        commonFunctions.stableStringify(componentData.value.outputTriggers)
    
    // Check input triggers changes
    const inputTriggersChanged = commonFunctions.stableStringify(updatedComponent.value.releaseInputTriggers) !== 
        commonFunctions.stableStringify(componentData.value.releaseInputTriggers)
    
    // Check global input event refs changes
    const globalInputEventRefsChanged = commonFunctions.stableStringify(updatedComponent.value.globalInputEventRefs) !== 
        commonFunctions.stableStringify(componentData.value.globalInputEventRefs)
    
    return outputTriggersChanged || inputTriggersChanged || globalInputEventRefsChanged
})

async function fetchPerspectives() {
    if (isAdmin && myUser.installationType !== 'OSS') {
        try {
            const response = await graphqlClient.query({
                query: gql`
                    query perspectives($org: ID!) {
                        perspectives(org: $org) {
                            uuid
                            name
                            org
                            createdDate
                            type
                        }
                    }`,
                variables: {
                    org: orguuid.value
                },
                fetchPolicy: 'no-cache'
            })
            orgPerspectives.value = response.data.perspectives || []
            
            // Set selected perspectives from component data
            if (updatedComponent.value && updatedComponent.value.perspectiveDetails) {
                selectedPerspectives.value = updatedComponent.value.perspectiveDetails.map((p: any) => p.uuid)
                originalPerspectives.value = [...selectedPerspectives.value]
            }
        } catch (err) {
            console.error('Error fetching perspectives:', err)
        }
    }
}

async function savePerspectives() {
    try {
        // TEA-9: a membership change that makes the component PUBLIC is confirmed first, on the
        // server's dry-run of exactly this list. A refusal (validation, archived) shows and stops.
        if (teaProfilesAvailable(myUser.installationType)) {
            const exposureResp: any = await loadTeaDocument(graphqlClient, {
                query: graphqlQueries.TeaMembershipExposureChangeGql,
                variables: { componentUuid: componentUuid, perspectiveUuids: selectedPerspectives.value },
                fetchPolicy: 'no-cache'
            })
            const delta = teaMembershipDelta(selectedPerspectives.value, updatedComponent.value?.perspectiveDetails,
                orgPerspectives.value)
            const confirm = teaConfirmBeforeMembership(exposureResp.data.teaMembershipExposureChange, delta.added,
                delta.removed, delta.names, isComponent.value ? 'component' : 'product')
            if (confirm) {
                const answer: any = await Swal.fire({ ...confirm, icon: 'warning', showCancelButton: true, cancelButtonText: 'Cancel' })
                if (!answer?.isConfirmed) return
            }
        }
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation setPerspectivesOnComponent($componentUuid: ID!, $perspectiveUuids: [ID!]!) {
                    setPerspectivesOnComponent(componentUuid: $componentUuid, perspectiveUuids: $perspectiveUuids) {
                        uuid
                        perspectiveDetails {
                            uuid
                            name
                            org
                            createdDate
                        }
                    }
                }`,
            variables: {
                componentUuid: componentUuid,
                perspectiveUuids: selectedPerspectives.value
            }
        })
        // The perspectives write saves the component row (even for an unchanged set): count it.
        ownComponentWrite()
        
        if (response.data && response.data.setPerspectivesOnComponent) {
            updatedComponent.value.perspectiveDetails = response.data.setPerspectivesOnComponent.perspectiveDetails
            originalComponent.value.perspectiveDetails = commonFunctions.deepCopy(updatedComponent.value.perspectiveDetails)
            originalPerspectives.value = [...selectedPerspectives.value]
            notify('success', 'Success', 'Perspectives updated successfully')
        }
    } catch (err: any) {
        console.error('Error saving perspectives:', err)
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.toString()))
    }
}

function resetPerspectives() {
    selectedPerspectives.value = [...originalPerspectives.value]
}


async function fetchCiIntegrations() {
    try {
        const resp = await graphqlClient.query({
            query: gql`
                          query ciIntegrations($org: ID!) {
                                ciIntegrations(org: $org) {
                                	uuid
                                    identifier
                                    org
                                    isEnabled
                                    type
                                    note
                                    capabilities
                              }
                          }`,
            variables: {
                org: orguuid.value
            },
            fetchPolicy: "network-only"
        })
        if (resp.data && resp.data.ciIntegrations) {
            ciIntegrations.value = resp.data.ciIntegrations
        }
    } catch (err) { 
        console.error(err)
    }
}


const visibilities = [
    {
        value: 'ORG_INTERNAL',
        label: 'Organization-Wide (default)'
    },
    // {
    //     value: 'ADMIN_INVITATION',
    //     label: 'Organization Admin Only'
    // },
    {
        value: 'PUBLIC',
        label: 'Public'
    }

]

const resolvedVisibilityLabel: ComputedRef<string | undefined> = computed((): string | undefined => {
    let vis: string | undefined = ""
    if (updatedComponent.value && updatedComponent.value.visibilitySetting) {
        let i = 0
        while (i < visibilities.length && !vis) {
            if (visibilities[i].value === updatedComponent.value.visibilitySetting) {
                vis = visibilities[i].label
            }
        }
    }
    return vis
})

const resourceGroupMap: ComputedRef<any> = computed((): any => {
    const amap: any = {}
    const storeApps = store.getters.allResourceGroups
    storeApps.forEach((a: any) => {
        amap[a.uuid] = a.name
    })
    return amap
})

const branches: ComputedRef<any> = computed((): any => {
    // Pull-request branches (names starting with pull/ or pullrequest/, a legacy
    // pipeline convention) stay in this list with a PR badge; tags have their own tab.
    const storeBranches = store.getters.branchesOfComponent(componentUuid).filter((b: any) => b.type !== 'TAG').map((b: any) => ({...b, key: b.uuid}))
    if (storeBranches && storeBranches.length) {
        // sort - TODO make sort configurable
        storeBranches.sort((a: any, b: any) => {
            if (isMain(a) > isMain(b)) {
                return -1
            } else if (isMain(a) < isMain(b)) {
                return 1
            } else if (a.name < b.name) {
                return -1
            } else if (a.name > b.name) {
                return 1
            } else {
                return 0
            }
        })
    }
    return storeBranches
})

const mainBranch: ComputedRef<string> = computed((): any => {
    let mainBranch
    if (branches.value && branches.value.length) {
        for (let i = 0; i < branches.value.length; i++) {
            if (isMain(branches.value[i])) {
                mainBranch = branches.value[i].uuid
            }
        }
        // default to 1st branch
        if (!mainBranch) mainBranch = branches.value[0].uuid
    }
    return mainBranch
})

const tags: ComputedRef<any> = computed((): any => {
    const storeBranches = store.getters.branchesOfComponent(componentUuid).filter((b: any) => b.type === 'TAG').map((b: any) => ({...b, key: b.uuid}))
    if (storeBranches && storeBranches.length) {
        // Sort by creation date in descending order (newest first)
        storeBranches.sort((a: any, b: any) => {
            const dateA = a.createdDate ? new Date(a.createdDate).getTime() : 0
            const dateB = b.createdDate ? new Date(b.createdDate).getTime() : 0
            return dateB - dateA
        })
    }
    return storeBranches
})

const branchesForEnvMapping: ComputedRef<any> = computed((): any => {
    const envMappingBranches: any = []
    if (branches.value && branches.value.length) {
        branches.value.forEach((br: any) => {
            let retObj = {
                label: br.name,
                value: br.uuid
            }
            envMappingBranches.push(retObj)
        })
    }
    return envMappingBranches
})

function selectBranch (uuid: string) {
    selectedBranchUuid.value = uuid
    branchCollapseState.value['branchCollapse' + uuid] = true
    
    // Only navigate if not already on this branch to avoid hijacking double-click
    if (route.params.branchuuid !== uuid) {
        // Clean up query params to prevent release view and settings modals from reopening
        const cleanQuery = { ...route.query }
        delete cleanQuery.release
        delete cleanQuery.branchSettingsView
        delete cleanQuery.componentSettingsView
        delete cleanQuery.componentSettingsTab
        delete cleanQuery.branchReleasePage
        delete cleanQuery.branchReleasePerPage
        
        router.push({
            name: isComponent.value ? 'ComponentsOfOrg' : 'ProductsOfOrg',
            params: {
                orguuid: route.params.orguuid,
                compuuid: componentUuid,
                branchuuid: selectedBranchUuid.value
            },
            query: cleanQuery
        })
    }
}

// A row in the Latest tab opens the branch in detail mode: the Latest tab
// owns the full width, so the branch pane only exists under the Branches tab.
function selectBranchFromLatest (uuid: string) {
    selectedTab.value = 'branches'
    selectedBranchUuid.value = uuid
    router.push({
        name: isComponent.value ? 'ComponentsOfOrg' : 'ProductsOfOrg',
        params: {
            orguuid: route.params.orguuid,
            compuuid: componentUuid,
            branchuuid: uuid
        },
        query: { ...route.query, tab: 'branches' }
    })
}

function handleTabChange (tabName: string) {
    // Branches / Feature Sets: open the base branch right away so the pane
    // is never empty on the first click. Other tabs start with no selection.
    let preselect = ''
    if (tabName === 'branches') {
        const list = branches.value || []
        const base = list.find((b: any) => b.type === 'BASE') || [...list].sort((a: any, b: any) => isMain(b) - isMain(a))[0]
        preselect = base ? base.uuid : ''
    }
    selectedBranchUuid.value = preselect

    router.push({
        name: isComponent.value ? 'ComponentsOfOrg' : 'ProductsOfOrg',
        params: {
            orguuid: route.params.orguuid,
            compuuid: componentUuid,
            ...(preselect ? { branchuuid: preselect } : {})
        },
        query: { ...route.query, tab: tabName }
    })
}

// Query-only navigations no longer remount the view (router-view keys on
// path), so browser back/forward across tab states must be applied to
// local state here; an absent param resolves exactly as on mount (the
// branch in the path keeps Branches open and stays selected). Only while
// this view's route is active: on route leave the params flip to the
// destination's. Local writes only.
watch(() => route.query.tab, (t) => {
    const here = (route.name === 'ComponentsOfOrg' || route.name === 'ProductsOfOrg') &&
        String(route.params.compuuid || '') === componentUuid
    if (!here) return
    const branchParam = route.params.branchuuid ? route.params.branchuuid.toString() : ''
    const branchType = branchParam ? store.getters.branchById(branchParam)?.type : undefined
    const next = resolveComponentPageTab({ queryTab: t, branchUuid: branchParam, branchType, isComponent: isComponent.value })
    if (next !== selectedTab.value) {
        selectedBranchUuid.value = branchParam
        selectedTab.value = next
    }
})

// Same for the settings-panel deep link. Open only while this view's route
// is active (on route leave the param flips to the destination's and must
// not trigger the async open cascade); closing on param removal mirrors
// the old remount (which discarded the modal without an unsaved prompt).
watch(() => route.query.componentSettingsView, async (v) => {
    const here = route.name === 'ComponentsOfOrg' || route.name === 'ProductsOfOrg'
    if (v === 'true' && here && !showComponentSettingsModal.value) {
        await openComponentSettings()
    } else if (v !== 'true' && showComponentSettingsModal.value) {
        showComponentSettingsModal.value = false
    }
})

const createBranchForm = ref<FormInst | null>(null)

const createBranchRules: FormRules = {
    name: {
        required: true,
        message: 'Branch name is required',
        trigger: ['blur', 'input'],
        validator: (rule: any, value: string) => {
            if (!value || value.trim() === '') {
                return new Error('Branch name cannot be empty')
            }
            return true
        }
    }
}

const createBranchObject: Ref<any> = ref({
    name: '',
    versionSchema: updatedComponent.value.featureBranchVersioning ? updatedComponent.value.featureBranchVersioning : 'Branch.Micro',
    component: componentUuid
})

const customBranchVersionSchema = ref('')

const outputTrigger = ref({
    uuid: '',
    name: '',
    type: '',
    toReleaseLifecycle: null,
    integration: '',
    users: [],
    notificationMessage: '',
    vcs: '',
    eventType: '',
    clientPayload: '',
    schedule: '',
    includeSuppressed: false,
    celClientPayload: '',
    snapshotApprovalEntry: null as string | null,
    snapshotLifecycle: null as string | null,
    approvedEnvironment: null as string | null,
    checkName: null as string | null,
    lockScope: 'BRANCH' as string,
    lockUnlockLevel: 'HUMAN' as string,
    lockAttestationRequirement: 'ANY' as string,
    lockReason: '' as string,
})
const snapshotMode = ref<'NONE' | 'APPROVAL' | 'LIFECYCLE'>('NONE')

function resetOutputTrigger () {
    outputTrigger.value = {
        uuid: '',
        name: '',
        type: '',
        toReleaseLifecycle: null,
        integration: '',
        users: [],
        notificationMessage: '',
        vcs: '',
        eventType: '',
        clientPayload: '',
        schedule: '',
        includeSuppressed: false,
        celClientPayload: '',
        snapshotApprovalEntry: null,
        snapshotLifecycle: null,
        approvedEnvironment: null,
        checkName: null,
        // Same cautious defaults the backend applies when a LOCK action leaves them unset:
        // the branch rather than the whole component, a person rather than nobody.
        lockScope: 'BRANCH',
        lockUnlockLevel: 'HUMAN',
        lockAttestationRequirement: 'ANY',
        lockReason: '',
    }
    snapshotMode.value = 'NONE'
}

// Sample templates the user can pre-fill into the EXTERNAL_VALIDATION
// output JSON / CEL fields and edit. The actual ReARM defaults are
// computed server-side at fire time (see SaasIntegrationService) — we
// can't preview them exactly here because they include the live
// release version + a metrics summary block. These templates are
// starting points that mirror the *shape* of the default and document
// the available CEL bindings inline.
const EXTERNAL_VALIDATION_CLIENT_PAYLOAD_TEMPLATE = JSON.stringify({
    title: 'ReARM verdict',
    summary: 'Edit this static JSON to fully override ReARM\u2019s default check-run output.',
    text: 'Replace this body with markdown describing your custom output.\n\nNote: setting this field disables ReARM\u2019s automatic metrics summary. Use the Dynamic CEL field below if you need live per-release values.'
}, null, 2)

const EXTERNAL_VALIDATION_CEL_PAYLOAD_TEMPLATE =
    "'{\"title\":\"ReARM verdict: ' + release.lifecycle + '\",\"summary\":\"Release ' + release.version + ' \u2014 ' + string(release.criticalVulns) + ' critical, ' + string(release.highVulns) + ' high\",\"text\":\"Edit this CEL to customise per-release output. Bindings: release.version, release.lifecycle, release.criticalVulns, release.highVulns, release.mediumVulns, release.lowVulns, release.securityViolations, release.licenseViolations, release.operationalViolations.\"}'"

function populateOutputTriggerClientPayloadDefault () {
    outputTrigger.value.clientPayload = EXTERNAL_VALIDATION_CLIENT_PAYLOAD_TEMPLATE
}

function populateOutputTriggerCelClientPayloadDefault () {
    outputTrigger.value.celClientPayload = EXTERNAL_VALIDATION_CEL_PAYLOAD_TEMPLATE
}

const inputTrigger: Ref<InputTriggerEvent> = ref({
    uuid: '',
    name: '',
    celExpression: '',
    outputEvents: [],
    outputEventsOnFalse: [],
    enabled: true,
    preconditionCelExpression: ''
})
const celExpressionError = ref('')
// Incomplete clauses reported by the two builders; either blocks the rule's Save.
const ruleConditionIssues = ref<string[]>([])
const rulePreconditionIssues = ref<string[]>([])

function resetInputTrigger () {
    inputTrigger.value = {
        uuid: '',
        name: '',
        celExpression: '',
        outputEvents: [],
        outputEventsOnFalse: [],
        preconditionCelExpression: '',
        enabled: true
    }
    celExpressionError.value = ''
}

const outputTriggersForInputForm = computed((): any => {
    let outputTriggers: any[] = []
    // Add local output triggers
    if (updatedComponent.value && updatedComponent.value.outputTriggers) {
        outputTriggers = updatedComponent.value.outputTriggers.map((ot: any) => {
            return {label: ot.name + ' (Local)', value: ot.uuid}
        })
    }
    // Add global output triggers from approval policy
    if (updatedComponent.value?.approvalPolicyDetails?.globalOutputEvents) {
        const globalTriggers = updatedComponent.value.approvalPolicyDetails.globalOutputEvents.map((ot: any) => {
            return {label: ot.name + ' (Global)', value: ot.uuid}
        })
        outputTriggers = [...outputTriggers, ...globalTriggers]
    }
    return outputTriggers
})

const approvalEntryOptionsForTriggers = computed((): any => {
    let options = []
    if (updatedComponent.value && updatedComponent.value.approvalPolicyDetails && updatedComponent.value.approvalPolicyDetails.approvalEntryDetails) {
        options = updatedComponent.value.approvalPolicyDetails.approvalEntryDetails.map((aed: any) => {
            return {label: aed.approvalName, value: aed.uuid}
        })
    }
    return options
})


function onCreateIdentifier () {
    return {
        idType: '',
        idValue: ''
    }
}

function onCreateContact () {
    return {
        name: '',
        contact: ''
    }
}

const lifecycleOptions = constants.LifecycleOptions.map((lo: any) => {return {label: lo.label, value: lo.key}})

const outputTriggerLifecycleOptions = constants.LifecycleValueOptions

const outputTriggerTypeOptions = [
    {label: 'Release Lifecycle Change', value: 'RELEASE_LIFECYCLE_CHANGE'},
    {label: 'Marketing Release Lifecycle Change', value: 'MARKETING_RELEASE_LIFECYCLE_CHANGE'},
    {label: 'External Integration', value: 'INTEGRATION_TRIGGER'},
    {label: 'External Validation', value: 'EXTERNAL_VALIDATION'},
    {label: 'Email Notification', value: 'EMAIL_NOTIFICATION'},
    {label: 'VDR Snapshot Artifact', value: 'VDR_SNAPSHOT_ARTIFACT'},
    {label: 'Add Approved Environment', value: 'ADD_APPROVED_ENVIRONMENT'},
    {label: 'Validate Pull Request', value: 'VALIDATE_PR'},
    {label: 'Invalidate Pull Request', value: 'INVALIDATE_PR'},
    {label: 'Pull Request Comment', value: 'PR_COMMENT'},
    {label: 'Lock', value: 'LOCK'}
]
// TEA-13: TEA Publish and TEA Hide after VDR Snapshot Artifact, where the backend serves TEA.
const outputTriggerTypeOptionsForSelect = computed(() => outputEventTypeOptionsForEdition(outputTriggerTypeOptions, myUser.installationType))

const externalValidationConclusionOptions = [
    {label: 'Success', value: 'success'},
    {label: 'Failure', value: 'failure'},
    {label: 'Neutral', value: 'neutral'},
    {label: 'Skipped', value: 'skipped'},
    {label: 'Cancelled', value: 'cancelled'}
]

// Global Input Event Refs management — opt-out semantics.
//
// Rules from the effective approval policy apply to the component by default.
// A per-component ref now means "this component has per-rule configuration"
// (a disable flag, output-override, or both). Absence of a ref means "use
// policy defaults" — equivalent to ref { disabled:false, override:false }.
//
// The same UI works whether the policy was assigned per-component
// (updatedComponent.approvalPolicyDetails populated) or via an org rule
// (effectiveApprovalPolicy.approvalPolicyDetails populated). We fall back
// across the two so org-rule-assigned components show the same controls.

const effectivePolicyDetails = computed((): any | null => {
    return updatedComponent.value?.approvalPolicyDetails
        || effectiveApprovalPolicy.value?.approvalPolicyDetails
        || null
})

const hasEffectivePolicy = computed((): boolean => {
    return !!effectivePolicyDetails.value
})

const policyGlobalInputEvents = computed((): any[] => {
    return effectivePolicyDetails.value?.globalInputEvents || []
})

const policyGlobalOutputEvents = computed((): any[] => {
    return effectivePolicyDetails.value?.globalOutputEvents || []
})

const allOutputEventsForOverride = computed((): any[] => {
    const options: any[] = []
    if (updatedComponent.value.outputTriggers) {
        updatedComponent.value.outputTriggers.forEach((ot: any) => {
            options.push({ label: ot.name + ' (Local)', value: ot.uuid })
        })
    }
    policyGlobalOutputEvents.value.forEach((oe: any) => {
        options.push({ label: oe.name + ' (Global)', value: oe.uuid })
    })
    return options
})

function isGlobalInputEventEnabled (uuid: string): boolean {
    const ref = getGlobalInputEventRef(uuid)
    return !ref || !ref.disabled
}

// Resolve an output-event uuid (as carried in a policy rule's
// `outputEvents` list) to its operator-facing name. Defaults the
// label to a uuid prefix when the event is missing from the
// resolved policy — keeps the row legible while still flagging that
// something is off.
function resolveGlobalOutputEventName (uuid: string): string {
    const oe = policyGlobalOutputEvents.value.find((e: any) => e.uuid === uuid)
    return oe?.name || (uuid ? `(missing: ${uuid.slice(0, 8)})` : '(missing)')
}

function getGlobalInputEventRef (uuid: string): any {
    if (!updatedComponent.value.globalInputEventRefs) return null
    return updatedComponent.value.globalInputEventRefs.find((ref: any) => ref.uuid === uuid)
}

function ensureGlobalInputEventRef (uuid: string): any {
    if (!updatedComponent.value.globalInputEventRefs) {
        updatedComponent.value.globalInputEventRefs = []
    }
    let ref = updatedComponent.value.globalInputEventRefs.find((r: any) => r.uuid === uuid)
    if (!ref) {
        ref = { uuid, disabled: false, overrideOutputEventsLocally: false, outputEventsOverride: [] }
        updatedComponent.value.globalInputEventRefs.push(ref)
    }
    return ref
}

function pruneGlobalInputEventRefIfDefault (uuid: string) {
    // A ref with disabled=false and no override has no meaning under opt-out
    // semantics — drop it so the saved record stays clean.
    const ref = getGlobalInputEventRef(uuid)
    if (!ref) return
    if (!ref.disabled && !ref.overrideOutputEventsLocally) {
        updatedComponent.value.globalInputEventRefs = updatedComponent.value.globalInputEventRefs.filter(
            (r: any) => r.uuid !== uuid
        )
    }
}

function toggleGlobalInputEventRef (uuid: string, enabled: boolean) {
    if (enabled) {
        const ref = getGlobalInputEventRef(uuid)
        if (ref) {
            ref.disabled = false
            pruneGlobalInputEventRefIfDefault(uuid)
        }
    } else {
        const ref = ensureGlobalInputEventRef(uuid)
        ref.disabled = true
    }
}

function toggleOverrideOutputEvents (uuid: string, override: boolean) {
    const ref = ensureGlobalInputEventRef(uuid)
    ref.overrideOutputEventsLocally = override
    if (!override) {
        ref.outputEventsOverride = []
        pruneGlobalInputEventRefIfDefault(uuid)
    }
}

function updateOutputEventsOverride (uuid: string, outputEvents: string[]) {
    const ref = ensureGlobalInputEventRef(uuid)
    ref.outputEventsOverride = outputEvents
}

function resetGlobalInputEventOverride (uuid: string) {
    const ref = getGlobalInputEventRef(uuid)
    if (!ref) return
    ref.overrideOutputEventsLocally = false
    ref.outputEventsOverride = []
    pruneGlobalInputEventRefIfDefault(uuid)
}

const defaultCloneBrProps = {
    name: '',
    type: '',
    schema: '',
    originalBranch: {
        name: 'loading',
        versionSchema: 'none'
    }
}

const cloneBrProps: Ref<any> = ref(commonFunctions.deepCopy(defaultCloneBrProps))
const customCloneVersionSchema = ref('')

const cloneBranchReset = function () {
    cloneBrProps.value.name = ''
    cloneBrProps.value.type = ''
    cloneBrProps.value.schema = componentData.value.featureBranchVersioning
    customCloneVersionSchema.value = ''
}

const cloneBranchSubmit = async function () {
    if (!cloneBrProps.value.name) { notify('warning', 'Missing', `Name of the new ${words.value.branchFirstUpper} is required`); return }
    const versionSchema = cloneBrProps.value.schema === 'custom_version' ? customCloneVersionSchema.value : cloneBrProps.value.schema
    const brProps = {
        name: cloneBrProps.value.name,
        branchUuid: cloneBrProps.value.originalBranch.uuid,
        versionSchema,
        branchType: cloneBrProps.value.type || null
    }
    try {
        const response: any = await store.dispatch('cloneBranch', brProps)
        await store.dispatch('fetchBranches', { componentId: componentUuid, forceRefresh: true })
        latestRefreshToken.value++
        cloneBranchReset()
        showCloneBranchModal.value = false
        notify('success', 'Cloned', `${words.value.branchFirstUpper} ${response.name} created`)
        selectBranch(response.uuid)
    } catch (error: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.message))
    }
}

const onCreateBranchSubmit = async function() {
    createBranchForm.value?.validate(async (errors) => {
        if (errors) {
            return
        }
        try {
            if (createBranchObject.value.versionSchema === 'custom_version') {
                createBranchObject.value.versionSchema = customBranchVersionSchema.value
            }
            const createBranchResp = await store.dispatch('createBranch', createBranchObject.value)
            await store.dispatch('fetchBranches', { componentId: componentUuid, forceRefresh: true })
            latestRefreshToken.value++
            onCreateBranchReset()
            showAddBranchModal.value = false
            selectBranch(createBranchResp.uuid)
        } catch (error: any) {
            alert('ERROR: ' + error.response.data.messag)
        }
    })
}

const onCreateBranchReset = async function() {
    createBranchObject.value = {
        name: '',
        versionSchema: updatedComponent.value.featureBranchVersioning ? updatedComponent.value.featureBranchVersioning : 'Branch.Micro',
        component: componentUuid
    }
    customBranchVersionSchema.value = ''
}

async function notify (type: NotificationType, title: string, content: string) {
    notification[type]({
        content: content,
        meta: title,
        duration: 3500,
        keepAliveOnHover: true
    })
}

const selectNewVcsRepo = ref(false)
const selectNewIntegrationRepo = ref(false)


const vcsRepos : Ref<any[]> = ref([])

const fetchVcsRepos = async function () : Promise<any[]> {
    let fetchedRepos = store.getters.vcsReposOfOrg(componentData.value.org)
    if (!fetchedRepos || !fetchedRepos.length) {
        fetchedRepos = await store.dispatch('fetchVcsRepos', componentData.value.org)
    }
    vcsRepos.value = fetchedRepos.map((repo: any) => {
        let repoObj = {
            label: repo.name + ' - ' + repo.uri,
            value: repo.uuid,
            uri: repo.uri
        }
        return repoObj
    })
    return vcsRepos.value
}

async function save (): Promise<boolean> {
    // Bound as a click handler, which receives the event: the revision cannot be an argument.
    // TEA-13: the public warning on every save that carries a new TEA publish piece (design 3.5).
    // false: nothing was sent.
    if (!(await confirmTeaPublishWiring())) return false
    await submitComponentSave(formRevision.value)
    return true
}

/** The public warning. true: proceed (nothing to confirm, or confirmed); false: send nothing. */
async function confirmTeaPublishWiring (): Promise<boolean> {
    if (!teaProfilesAvailable(myUser.installationType)) return true
    const rules = policyGlobalInputEvents.value
    const globals = policyGlobalOutputEvents.value
    const added = teaPublishWiringAdded(componentData.value, updatedComponent.value, rules, globals)
    if (added.length === 0) return true
    let view: TeaEditorView | null = null
    try {
        const resp: any = await loadTeaDocument(graphqlClient, {
            query: graphqlQueries.TeaProfileEditorViewGql,
            variables: { org: orguuid.value, scope: 'COMPONENT', object: componentUuid },
            fetchPolicy: 'no-cache',
        })
        view = resp.data.teaProfileEditorView
    } catch (err: any) {
        console.error(err)
        notify('error', 'Error', `Could not read the TEA profile of this ${words.value.component}; nothing was saved. ${err?.message || ''}`)
        return false
    }
    const c = teaConfirmBeforeAutoPublish(view, teaPerspectiveNames(), words.value.component,
        teaActionNames(added, updatedComponent.value.outputTriggers, globals))
    if (!c) return true
    const answer = await Swal.fire({ ...c, icon: 'warning', showCancelButton: true, cancelButtonText: 'Cancel' })
    return Boolean(answer?.isConfirmed)
}

async function submitComponentSave (expected: number | null) {
    // approvalPolicy is sent as null both for "leave unchanged" (server
    // convention) and "clear" (UI operator hit the clearable X). We
    // disambiguate by setting an explicit clearApprovalPolicy flag when
    // the prior saved value was non-null and the in-memory value has
    // gone to null — the server then knows to actually clear it.
    const payload: any = { ...updatedComponent.value }
    if (componentData.value?.approvalPolicy && !updatedComponent.value.approvalPolicy) {
        payload.clearApprovalPolicy = true
    }
    // Owner rides the same UpdateComponentInput. owner:null means "no
    // change" server-side, so a staged clear is an explicit flag.
    if (stagedOwnerChange.value === 'set') {
        payload.owner = { ownerType: ownerDraftType.value, ownerRef: ownerDraftRef.value }
    } else if (stagedOwnerChange.value === 'clear') {
        payload.clearOwner = true
    }
    // TPF-62: the revision the form was read at; the server refuses the save if the component
    // changed since.
    if (expected !== null) payload.expectedRevision = expected
    const ownerWasStaged = stagedOwnerChange.value !== 'none'
    try {
        updatedComponent.value = commonFunctions.deepCopy(await store.dispatch('updateComponent', payload))
        revisionSaved(expected)
        // Update originalComponent to match current state so hasComponentChanges() returns false
        originalComponent.value = commonFunctions.deepCopy(updatedComponent.value)
        // Refresh the effective-policy snapshot so the provenance card
        // reflects whatever the operator just saved (or cleared, in which
        // case the resolver may now fall through to an org rule).
        await fetchEffectiveApprovalPolicy()
        // Re-read ownership so the label and the staging baseline reflect
        // the just-saved (or just-cleared) owner.
        if (ownerWasStaged) await loadOwnership()
        notify('success', 'Success', `${words.value.componentFirstUpper} updated successfully`)
    } catch (err: any) {
        // A stale-revision refusal: the panel is the message, so no toast. Rethrown so that
        // saveTriggers still sees a failure.
        if (revisionRefused(err, (rev) => submitComponentSave(rev))) throw err
        // RelizaException surfaces as BAD_REQUEST with the actual
        // domain message (e.g. "Cannot clear approval policy while
        // component references global events…"). Otherwise it's a
        // generic backend error — still better to show the message
        // than fail silently to the console.
        const msg = err?.message || ''
        // Defer CEL errors to saveTriggers' specialised formatter so we
        // don't double-notify the operator when triggers fail.
        if (!msg.includes('Invalid CEL expression')) {
            notify('error', 'Save failed', commonFunctions.parseGraphQLError(msg || 'Unknown error'))
        }
        // Re-throw so callers that wrap save() (e.g. saveTriggers)
        // can still react to it.
        throw err
    }
}

function stripGraphQLMetadata(triggers: any[], stripScope: boolean = false) {
    if (!triggers) return triggers
    return triggers.map((trigger: any) => {
        const cleaned: any = { ...trigger }
        delete cleaned.__typename
        if (stripScope) delete cleaned.scope
        
        // Remove temporary UUID when saving (client-side tracking only)
        if (stripScope && cleaned.uuid && cleaned.uuid.startsWith('temp-')) {
            cleaned.uuid = ''
        }
        
        // Clean output events
        if (cleaned.outputEvents) {
            cleaned.outputEvents = cleaned.outputEvents.map((oe: any) => {
                if (typeof oe === 'string') return oe
                const cleanedOe = { ...oe }
                delete cleanedOe.__typename
                if (stripScope) delete cleanedOe.scope
                return cleanedOe
            })
        }
        
        return cleaned
    })
}

async function saveTriggers() {
    // New output triggers added inline from "+ Create new action" inside a
    // rule modal carry a temp-prefixed uuid that the rule references via
    // outputEvents / outputEventsOnFalse. stripGraphQLMetadata rewrites
    // the trigger's own uuid to "" so the server generates a fresh one,
    // but it does NOT rewrite the references inside rules — leaving the
    // rule pointing at a non-existent temp uuid and the backend choking
    // with SERVICE_ERROR. Before stripping, remap each temp uuid on an
    // output trigger to a real client-generated UUID (which the backend
    // respects on updateComponent), and rewrite the same uuid in every
    // rule's outputEvents/outputEventsOnFalse so the binding survives.
    const tempToRealUuid: Record<string, string> = {}
    if (updatedComponent.value.outputTriggers) {
        for (const t of updatedComponent.value.outputTriggers) {
            if (t.uuid && typeof t.uuid === 'string' && t.uuid.startsWith('temp-')) {
                const real = crypto.randomUUID()
                tempToRealUuid[t.uuid] = real
                t.uuid = real
            }
        }
    }
    if (Object.keys(tempToRealUuid).length > 0 && updatedComponent.value.releaseInputTriggers) {
        for (const rule of updatedComponent.value.releaseInputTriggers) {
            if (Array.isArray(rule.outputEvents)) {
                rule.outputEvents = rule.outputEvents.map((uuid: string) => tempToRealUuid[uuid] || uuid)
            }
            if (Array.isArray(rule.outputEventsOnFalse)) {
                rule.outputEventsOnFalse = rule.outputEventsOnFalse.map((uuid: string) => tempToRealUuid[uuid] || uuid)
            }
        }
    }

    // Strip scope and __typename before saving to backend
    updatedComponent.value.outputTriggers = stripGraphQLMetadata(updatedComponent.value.outputTriggers, true)
    updatedComponent.value.releaseInputTriggers = stripGraphQLMetadata(updatedComponent.value.releaseInputTriggers, true)

    try {
        const sent = await save()
        if (sent) {
            componentData.value = commonFunctions.deepCopy(updatedComponent.value)
            // TEA-13: the PUBLIC badge follows what was just saved.
            await loadTeaBanner()
        }
    } catch (error: any) {
        // save() already surfaced the underlying error via notify; we
        // only need to handle here when CEL needs the specialised
        // formatting (which save's generic parse won't catch).
        const msg: string = error?.message || ''
        if (msg.includes('Invalid CEL expression')) {
            notify('error', 'Invalid CEL Expression', msg.replace(/^.*Invalid CEL expression[:\s]*/i, 'Invalid CEL expression: '))
        }
    }
}

function resetTriggers() {
    if (!componentData.value) return
    // Straight copy from componentData so hasTriggerChanges returns false
    updatedComponent.value.outputTriggers = commonFunctions.deepCopy(componentData.value.outputTriggers)
    updatedComponent.value.releaseInputTriggers = commonFunctions.deepCopy(componentData.value.releaseInputTriggers)
    updatedComponent.value.globalInputEventRefs = commonFunctions.deepCopy(componentData.value.globalInputEventRefs)
}

const hasCoreSettingsChanges: ComputedRef<boolean> = computed((): boolean => {
    if (!updatedComponent.value || !componentData.value) return false
    
    // Check authentication changes
    const updAuth = updatedComponent.value.authentication
    const origAuth = componentData.value.authentication
    const authChanged = (!!updAuth !== !!origAuth) ||
        (updAuth && origAuth &&
        (updAuth.type !== origAuth.type ||
         updAuth.login !== origAuth.login ||
         updAuth.password !== origAuth.password))
    
    return updatedComponent.value.name !== componentData.value.name ||
        updatedComponent.value.kind !== componentData.value.kind ||
        updatedComponent.value.versionSchema !== componentData.value.versionSchema ||
        updatedComponent.value.versionType !== componentData.value.versionType ||
        updatedComponent.value.marketingVersionSchema !== componentData.value.marketingVersionSchema ||
        updatedComponent.value.featureBranchVersioning !== componentData.value.featureBranchVersioning ||
        (updatedComponent.value.branchSuffixMode || null) !== (componentData.value.branchSuffixMode || null) ||
        updatedComponent.value.defaultConfig !== componentData.value.defaultConfig ||
        updatedComponent.value.repoPath !== componentData.value.repoPath ||
        updatedComponent.value.vcs !== componentData.value.vcs ||
        updatedComponent.value.approvalPolicy !== componentData.value.approvalPolicy ||
        authChanged ||
        commonFunctions.stableStringify(updatedComponent.value.identifiers) !== commonFunctions.stableStringify(componentData.value.identifiers) ||
        (updatedComponent.value.sidPurlOverride || null) !== (componentData.value.sidPurlOverride || null) ||
        commonFunctions.stableStringify(updatedComponent.value.sidAuthoritySegments || []) !== commonFunctions.stableStringify(componentData.value.sidAuthoritySegments || []) ||
        ((updatedComponent.value.isInternal || 'INTERNAL') !== (componentData.value.isInternal || 'INTERNAL')) ||
        commonFunctions.stableStringify(updatedComponent.value.contacts || []) !== commonFunctions.stableStringify(componentData.value.contacts || []) ||
        stagedOwnerChange.value !== 'none'
})

function resetCoreSettings() {
    if (!componentData.value) return
    updatedComponent.value.name = componentData.value.name
    updatedComponent.value.kind = componentData.value.kind
    updatedComponent.value.versionSchema = componentData.value.versionSchema
    updatedComponent.value.versionType = componentData.value.versionType
    updatedComponent.value.marketingVersionSchema = componentData.value.marketingVersionSchema
    updatedComponent.value.featureBranchVersioning = componentData.value.featureBranchVersioning
    updatedComponent.value.branchSuffixMode = componentData.value.branchSuffixMode
    updatedComponent.value.defaultConfig = componentData.value.defaultConfig
    updatedComponent.value.repoPath = componentData.value.repoPath
    updatedComponent.value.vcs = componentData.value.vcs
    updatedComponent.value.approvalPolicy = componentData.value.approvalPolicy
    updatedComponent.value.identifiers = commonFunctions.deepCopy(componentData.value.identifiers)
    updatedComponent.value.sidPurlOverride = componentData.value.sidPurlOverride
    updatedComponent.value.sidAuthoritySegments = commonFunctions.deepCopy(componentData.value.sidAuthoritySegments) || []
    updatedComponent.value.isInternal = componentData.value.isInternal
    updatedComponent.value.contacts = commonFunctions.deepCopy(componentData.value.contacts) || []
    resetOwnerDraft()
    
    // Reset marketing version enabled state
    marketingVersionEnabled.value = componentData.value.versionType === 'MARKETING'
    
    // Reset authentication if it exists
    if (componentData.value.authentication && updatedComponent.value.authentication) {
        updatedComponent.value.authentication = commonFunctions.deepCopy(componentData.value.authentication)
    }
}

const updateComponentResourceGroup = async function () {
    updatedComponent.value = commonFunctions.deepCopy(await store.dispatch('updateComponentResourceGroup', updatedComponent.value))
}

const setComponentVisibility = async function (newVisValue: string) {
    const onSwalConfirm = async function () {
        try {
            updatedComponent.value.visibilitySetting = newVisValue
            updatedComponent.value = commonFunctions.deepCopy(await store.dispatch('setComponentVisibility', updatedComponent.value))
        } catch (err: any) {
            Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
        }
    }
    const swalData: SwalData = {
        questionText: `Are you sure you want to change the Visibility of the ${updatedComponent.value.name} ${words.value.component} to "${newVisValue}"?`,
        successTitle: 'Saved!',
        successText: `The visibility of the ${updatedComponent.value.name} ${words.value.component} has been modified to "${newVisValue}".`,
        dismissText: `Visibility Modification has been cancelled. The visibility remains as "${componentData.value.visibilitySetting}".`
    }
    await commonFunctions.swalWrapper(onSwalConfirm, swalData, notify)

    
}

const triggerIntegration = function (integrationUuid: string) {
    // axios.put('/api/manual/v1/component/triggerIntegration/' + componentData.value.uuid + '/' + integrationUuid).then((response) => {
    //     if (response.data.successful) {
    //         notify('success', 'Triggered', `Successfully sent trigger built event to CI, code = ${response.data.code}`)
    //     } else {
    //         notify('error', 'Error', `Error on CI build, code = ${response.data.code}. Please check your CI configuration.`)
    //     }
    // })
}

const deployedToFields = [
    {
        key: 'instance',
        title: 'Instance',
        render(row: any) {
            return h('div',[
                h('a', {
                    href: `/instancesOfOrg/${updatedComponent.value.org}/${row.instanceUuid}`
                },
                [
                    h('span', row.instanceUri)
                ]
                ),
                
            ])
        }
    },
    {
        key: 'namespace',
        title: 'Namespace'
    },
    {
        key: 'environment',
        title: 'Environment'
    },
    {
        key: 'branch',
        title: 'Branch',
        render(row: any) {
            return h('span',row.branch.name)
        }
    },
    {
        key: 'releaseVersion',
        title: 'Version',
        render(row: any) {
            let el = h('span', 'Not Matched')
            if(row.releaseVersion){
                el = h('div', [
                    h('a', {
                        onClick: (e: Event) => { 
                            e.preventDefault() 
                            showReleaseModal(row.releaseUuid)
                        },
                        href: '#'
                    },
                    [h('span', row.releaseVersion)]
                    )
                    
                ])
            }
            return el
        }
    }
]

const deleteIntegration = async function (integrationUuid: string) {
    let deleteObj = {
        componentUuid: updatedComponent.value.uuid,
        integrationUuid
    }
    updatedComponent.value = commonFunctions.deepCopy(await store.dispatch('deleteComponentIntegration', deleteObj))
}

const getVcsRepoObjById = function (repoId: string) {
    let myVcsRepo : any
    for (let i=0; i < vcsRepos.value.length && !myVcsRepo; i++) {
        if (vcsRepos.value[i].value === repoId) {
            myVcsRepo = vcsRepos.value[i]
        }
    }
    return myVcsRepo
}

const navigateToVulnAnalysis = function () {
    if (!componentData.value) return
    
    const query: Record<string, string> = {
        componentProduct: componentData.value.uuid,
        type: componentData.value.type
    }
    
    router.push({
        name: 'VulnerabilityAnalysis',
        params: { orguuid: componentData.value.org },
        query
    })
}

const archiveComponent = async function () {
    const swalResult = await Swal.fire({
        titleText: `Are you sure you want to archive the ${updatedComponent.value.name} ${words.value.component}?`,
        text: `If you proceed, the ${words.value.component} will be archived and you will not have access to its data.`,
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, archive!',
        cancelButtonText: 'No, cancel'
    })

    if (swalResult.value) {
        const orgUuid = componentData.value.org
        const componentName = updatedComponent.value.name
        const isComponent = words.value.componentFirstUpper === 'Component'
        let archiveComponentParams = {
            componentUuid: componentData.value.uuid,
            orgUuid: orgUuid
        }
        try {
            let archived = await store.dispatch('archiveComponent', archiveComponentParams)
            if (archived) {
                Swal.fire({ titleText: 'Archived!', text: `${words.value.componentFirstUpper} "${componentName}" has been archived successfully.`, icon: 'success' })
                if (isComponent) {
                    router.push({ name: 'ComponentsOfOrg', params: { orguuid: orgUuid } })
                } else {
                    router.push({ name: 'ProductsOfOrg', params: { orguuid: orgUuid } })
                }
            }
        } catch (err: any) {
            const retained = retentionRefusal(err)
            if (retained !== null) {
                Swal.fire({ titleText: 'Not archived', text: retained, icon: 'warning' })
            } else {
                Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
            }
        }
    } else if (swalResult.dismiss === Swal.DismissReason.cancel) {
        notify('info', 'Cancelled', `${words.value.componentFirstUpper} archiving cancelled. Your ${words.value.component} is still active.`)
    }
}

const updateComponentKind = function (updKind: string) {
    updatedComponent.value.kind = updKind
    if (updatedComponent.value.kind === 'HELM') {
        if (!updatedComponent.value.authentication) {
            updatedComponent.value.authentication = {
                type: 'NOCREDS',
                login: '',
                password: ''
            }
        }
        fetchSecretsIfAllowed()
    }
}

const componentAuthTypes = [
    { value: 'NOCREDS', label: 'No Credentials'},
    { value: 'CREDS', label: 'Helm Credentials'},
    { value: 'ECR', label: 'ECR Credentials'}
]

const secrets = ref([])

const fetchSecretsIfAllowed = async function() {
    if (isWritable.value && supportsComponentKind) {
        secrets.value = await loadSecrets(componentData.value.org)
    }
}

// Write access can resolve after the one-off fetches above (a perspective- or
// component-scoped permission depends on store state that loads later), and the
// secret selects appear as soon as it does, so fetch then too.
watch(isWritable, (writable: boolean) => {
    if (writable && updatedComponent.value?.kind === 'HELM') fetchSecretsIfAllowed()
})

const environmentTypes = ref<string[]>([])

const loadEnvTypes = async function() {
    if (environmentTypes.value.length > 0) return
    const resp = await graphqlClient.query({
        query: graphqlQueries.EnvironmentTypesGql,
        variables: { orgUuid: updatedComponent.value.org }
    })
    environmentTypes.value = resp.data.environmentTypes || []
}

const environmentTypeOptions = computed((): any[] => {
    return environmentTypes.value.map((et: string) => ({ label: et, value: et }))
})

const branchTypes = [{label: 'Feature', value: 'FEATURE'}, {label: 'Release', value: 'RELEASE'}]
const selectedReleaseUuid: Ref<string> = ref('')
const showEditReleaseModal: Ref<boolean> = ref(false)
const showReleaseModal = function (rluuid: string) {
    selectedReleaseUuid.value = rluuid
    showEditReleaseModal.value = true
    // this.$refs['modal-component-edit-release'].show()
}

const marketingVersionEnabled = ref(updatedComponent.value.versionType === 'MARKETING')

const branchSuffixModeLabels: Record<string, string> = {
    INHERIT: 'Inherit',
    APPEND: 'Append',
    NO_APPEND: 'Never Append',
    APPEND_EXCEPT_FOLLOW_VERSION: 'Append Except when Following Version'
}

const componentBranchSuffixModeOptions = computed(() => {
    const br = words.value?.branchFirstUpper || 'Branch'
    return [
        { label: `${branchSuffixModeLabels.INHERIT} (use organization setting)`, value: 'INHERIT' },
        { label: branchSuffixModeLabels.APPEND, value: 'APPEND' },
        { label: branchSuffixModeLabels.NO_APPEND, value: 'NO_APPEND' },
        { label: branchSuffixModeLabels.APPEND_EXCEPT_FOLLOW_VERSION, value: 'APPEND_EXCEPT_FOLLOW_VERSION' }
    ].map(o => ({ ...o, label: o.label.replace(/Branch/g, br) }))
})

const branchSuffixModeTooltip = computed((): string => {
    const br = words.value?.branchFirstUpper || 'Branch'
    return [
        `${branchSuffixModeLabels.INHERIT}: use the organization default.`,
        `${branchSuffixModeLabels.APPEND}: ${br.toLowerCase()}es get a namespace suffix (e.g., 1.2.3-feat_login).`,
        `${branchSuffixModeLabels.NO_APPEND}: no ${br.toLowerCase()} suffix; on conflict the next version continues the component-wide sequence (0.1.0, 0.1.1 → 0.1.2); -0, -1, -2... only when no new version can be derived (e.g., pinned follow version).`,
        `${branchSuffixModeLabels.APPEND_EXCEPT_FOLLOW_VERSION}: append suffix unless the ${br.toLowerCase()} has a "follow version" dependency.`
    ].join('\n')
})

const componentBranchSuffixModeModel = computed({
    get (): string {
        return updatedComponent.value?.branchSuffixMode || 'INHERIT'
    },
    set (v: string) {
        if (!updatedComponent.value) return
        updatedComponent.value.branchSuffixMode = v === 'INHERIT' ? null : v
    }
})

// --- sid PURL — component-level override + isInternal classification ---

const isInternalLabels: Record<string, string> = {
    INTERNAL: 'Internal (our own component)',
    EXTERNAL: 'External (tracked third-party dependency)'
}

const isInternalOptions = [
    { label: isInternalLabels.INTERNAL, value: 'INTERNAL' },
    { label: isInternalLabels.EXTERNAL, value: 'EXTERNAL' }
]

const isInternalTooltip = [
    'INTERNAL: this component is software your organization owns. When sid is enabled, releases',
    '  of this component get a platform-stamped sid PURL using the org/perspective authority.',
    'EXTERNAL: this component is a third-party dependency tracked inside your org (e.g. a watched',
    '  open-source library). The platform never stamps your authority on EXTERNAL components —',
    '  vendor-supplied identifiers on the component pass through to releases unchanged.',
    '',
    'EXTERNAL is a hard ceiling: even with sid enabled in strict mode, EXTERNAL components',
    'do not receive a platform-stamped sid PURL.'
].join('\n')

const componentIsInternalModel = computed({
    get (): string {
        return updatedComponent.value?.isInternal || 'INTERNAL'
    },
    set (v: string) {
        if (!updatedComponent.value) return
        updatedComponent.value.isInternal = v
    }
})

const sidPurlOverrideLabels: Record<string, string> = {
    INHERIT: 'Inherit from organization',
    ENABLE: 'Enable for this component',
    DISABLE: 'Disable for this component'
}

const sidPurlOverrideOptions = [
    { label: sidPurlOverrideLabels.INHERIT, value: 'INHERIT' },
    { label: sidPurlOverrideLabels.ENABLE, value: 'ENABLE' },
    { label: sidPurlOverrideLabels.DISABLE, value: 'DISABLE' }
]

const sidPurlOverrideTooltip = [
    'Component-level sid override (D3). Only honored when the org is in "Enabled — flexible".',
    'INHERIT: defer to perspective (if any) or org default.',
    'ENABLE: emit sid for releases of this component (under FLEXIBLE only).',
    'DISABLE: skip sid for releases of this component (under FLEXIBLE only).',
    '',
    'Disabled when the org is in "Enabled — strict" or "Disabled" mode, or when this',
    'component is marked EXTERNAL.'
].join('\n')

const sidAuthoritySegmentsTooltip = [
    'Component-level authority segments. Decoded values; the platform encodes spaces and',
    'special characters at emission time. Optional — leave empty to inherit org segments.',
    '',
    'First segment is the authority:',
    '  - Domain form (contains a dot, e.g. "tenant.example.com"): self-asserted.',
    '  - Registry form (no dot): must be registered in the upstream PURL registry.',
    '',
    'Additional segments are publisher / business-unit / product-line context.'
].join('\n')

const componentSidPurlOverrideModel = computed({
    get (): string {
        return updatedComponent.value?.sidPurlOverride || 'INHERIT'
    },
    set (v: string) {
        if (!updatedComponent.value) return
        updatedComponent.value.sidPurlOverride = v === 'INHERIT' ? null : v
    }
})

const orgSidPurlMode = computed((): string => myorg.value?.settings?.sidPurlMode || 'DISABLED')

const sidPurlOverrideDisabled = computed((): boolean => {
    if (componentIsInternalModel.value === 'EXTERNAL') return true
    return orgSidPurlMode.value !== 'ENABLED_FLEXIBLE'
})

const sidPurlOverrideDisabledReason = computed((): string => {
    if (componentIsInternalModel.value === 'EXTERNAL') {
        return 'Disabled because this component is EXTERNAL. EXTERNAL components never emit a platform-stamped sid PURL.'
    }
    if (orgSidPurlMode.value === 'DISABLED') {
        return 'Disabled because the organization has sid PURL turned off. Enable it in Admin Settings → Software Identification.'
    }
    if (orgSidPurlMode.value === 'ENABLED_STRICT') {
        return 'Disabled because the organization is in "Enabled — strict" mode (no per-component overrides). Switch to "Enabled — flexible" in Admin Settings to allow component overrides.'
    }
    return ''
})

const componentBranchSuffixModeLabel = computed((): string => {
    return branchSuffixModeLabels[componentBranchSuffixModeModel.value] || componentBranchSuffixModeModel.value
})

const componentBranchSuffixModeEffective = computed((): string => {
    const current = componentBranchSuffixModeModel.value
    if (current !== 'INHERIT') {
        return `This ${(words.value?.component || 'component').toLowerCase()} uses: ${branchSuffixModeLabels[current]}.`
    }
    const orgMode = myorg.value?.settings?.branchSuffixMode
    if (orgMode && orgMode !== 'INHERIT') {
        return `Currently inheriting: ${branchSuffixModeLabels[orgMode]} (from organization).`
    }
    return `Currently inheriting: ${branchSuffixModeLabels.APPEND} (default).`
})

function toggleMarketingVersion (value: boolean) {
    if(value){
        updatedComponent.value.versionType = 'MARKETING'
    }
    else{
        updatedComponent.value.versionType = 'DEV'
    }
}
let clickTimer: ReturnType<typeof setTimeout> | null = null
let preventSingleClick = false

const rowProps = (row: any) => {
    return {
        style: 'cursor: pointer;',
        onDblclick: () => {
            if (bulkArchiveMode.value) return   // TPF-78 T-1: no navigation in the selection mode
            // Clear the single-click timer and prevent single-click action
            if (clickTimer) {
                clearTimeout(clickTimer)
                clickTimer = null
            }
            preventSingleClick = true
            
            router.push({
                name: isComponent.value ? 'ComponentsOfOrg' : 'ProductsOfOrg',
                params: {
                    orguuid: route.params.orguuid,
                    compuuid: componentUuid,
                    branchuuid: row.uuid
                },
                query: {
                    branchSettingsView: 'true'
                }
            })
        },
        onClick: (e: MouseEvent) => {
            // TPF-78 T-1: in the selection mode a row click toggles the row and never navigates; a
            // click in the selection cell is naive-ui's own checkbox, which already updated the keys
            // through v-model:checked-row-keys and bubbles here (architecture 3.7).
            const keysRef = row.type === 'TAG' ? checkedTagKeys : checkedBranchKeys
            const r = rowClickAction(bulkArchiveMode.value, row, e.target, keysRef.value)
            if (r.action !== 'select') {
                if (clickTimer) { clearTimeout(clickTimer); clickTimer = null }
                if (r.action === 'toggle') keysRef.value = r.keys
                return
            }
            // Delay single-click action to detect if it's part of a double-click
            if (clickTimer) {
                clearTimeout(clickTimer)
            }
            
            clickTimer = setTimeout(() => {
                if (!preventSingleClick) {
                    selectBranch(row.uuid)
                }
                preventSingleClick = false
                clickTimer = null
            }, 250) // 250ms delay to detect double-click
        }
    }
}
const branchRowClassName = (row: any) => {
    return selectedBranchUuid.value === row.uuid ? 'selectedRow' : ''
}
async function archiveBranchFromList (row: any) {
    if (!row || !row.uuid || row.type === 'BASE') return
    const onSwalConfirm = async function () {
        try {
            await store.dispatch('archiveBranch', {
                branchUuid: row.uuid,
                componentUuid: componentUuid,
            })
        } catch (err: any) {
            Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
        }
    }
    const swalData: SwalData = {
        questionText: `Are you sure you want to archive ${words.value.branch} "${row.name}"?`,
        successTitle: 'Archived!',
        successText: `${words.value.branchFirstUpper} "${row.name}" has been archived.`,
        dismissText: `Archive cancelled.`,
    }
    await commonFunctions.swalWrapper(onSwalConfirm, swalData, notify)
}

// Action cells sit on a row whose click / double-click selects or opens the
// branch. The whole cell swallows both events so a click near the icon can't
// switch the selection.
const actionCell = (children: any) => h('div', {
    style: 'display: flex; justify-content: center; align-items: center; min-height: 28px;',
    onClick: (e: Event) => e.stopPropagation(),
    onDblclick: (e: Event) => e.stopPropagation(),
}, children)

function archiveActionCell (row: any) {
    if (!isWritable.value || row.type === 'BASE') return null
    return actionCell(h(NIcon, {
        title: 'Archive ' + words.value.branchFirstUpper,
        class: 'icons clickable',
        size: 22,
        onClick: (e: Event) => { e.stopPropagation(); archiveBranchFromList(row) },
    }, () => h(Trash)))
}

const branchFields: any[] = [
    {
        title: () => {
            return h('div', { style: 'display: flex; align-items: center; gap: 8px;' }, [
                h('span', words.value.branchFirstUpper),
                isWritable.value ? h(
                    Icon,
                    {
                        class: 'clickable',
                        size: 20,
                        title: 'Create ' + words.value.branchFirstUpper,
                        onClick: () => { showAddBranchModal.value = true }
                    },
                    () => h(CirclePlus)
                ) : null,
                (isWritable.value && myUser.installationType !== 'OSS') ? h(
                    Icon,
                    {
                        class: 'clickable',
                        size: 20,
                        title: 'Select ' + words.value.branchFirstUpperPlural + ' to archive',
                        'data-testid': 'bulk-archive-toggle',
                        onClick: () => { bulkArchiveMode.value = !bulkArchiveMode.value; if (!bulkArchiveMode.value) { checkedBranchKeys.value = []; checkedTagKeys.value = [] } }
                    },
                    () => h(Trash)
                ) : null
            ])
        },
        key: 'name',
        render: (row: any) => {
            const children: any[] = [h('span', row.name)]
            if (row.type === 'PULL_REQUEST') {
                children.push(h(NTag, { size: 'small', type: 'info', bordered: false, title: 'Pull request branch' }, () => 'PR'))
            }
            if (row.type === 'BASE') {
                children.push(h(NTooltip, { trigger: 'hover' }, {
                    trigger: () => h(NIcon, {
                        size: 16,
                        color: '#f0a020',
                        style: 'cursor: help;'
                    }, () => h(Star)),
                    default: () => h('div', { style: 'max-width: 360px;' }, [
                        h('div', { style: 'font-weight: 600; margin-bottom: 4px;' }, `This is the base ${words.value.branch}.`),
                        h('ul', { style: 'margin: 0; padding-left: 18px;' }, [
                            h('li', `Each ${words.value.component} must have exactly one base ${words.value.branch}.`),
                            h('li', `The base ${words.value.branch} cannot be archived.`),
                            h('li', `It takes priority during auto-integrate resolutions (especially when using pattern matching).`)
                        ])
                    ])
                }))
            }
            return h('div', { style: 'display: flex; align-items: center; gap: 6px;' }, children)
        }
    },
    {
        title: 'Schema',
        key: 'versionSchema',
        render: (row: any) => row.versionSchema ? row.versionSchema : 'Not set'
    },
    {
        title: '',
        key: 'archive',
        width: 50,
        render: archiveActionCell,
    },]

// Clone lives on product feature sets for writers. isComponent / isWritable
// only settle once the component loads, so the column is attached reactively
// rather than pushed once at setup (which silently never ran for products).
const cloneBranchColumn = {
    title: '',
    key: 'manage',
    width: 50,
    render: (row: any) => {
        return actionCell(h(
            NIcon,
            {
                title: 'Clone ' + words.value.branchFirstUpper,
                class: 'icons clickable',
                size: 25,
                onClick: (e: Event) => { e.stopPropagation(); cloneBrProps.value.originalBranch = row; cloneBrProps.value.schema = componentData.value.featureBranchVersioning; customCloneVersionSchema.value = ''; showCloneBranchModal.value = true }
            },
            () => h(Copy)
        ))
    }
}
// TPF-78: the one selection column of both tables, shown only in the selection mode; the base
// branch's checkbox is disabled.
const selectionColumn = {
    type: 'selection',
    disabled: (row: any) => !selectableBranch(row)
}

const branchColumns = computed(() => {
    const base = (!isComponent.value && isWritable.value) ? [...branchFields, cloneBranchColumn] : branchFields
    return bulkArchiveMode.value ? [selectionColumn, ...base] : base
})

const branchTableRowKey = (row: any) => row.uuid

const tagBaseFields: any[] = [
    {
        title: () => {
            return h('div', { style: 'display: flex; align-items: center; gap: 8px;' }, [
                h('span', 'Tag'),
                (isWritable.value && myUser.installationType !== 'OSS') ? h(
                    Icon,
                    {
                        class: 'clickable',
                        size: 20,
                        title: 'Select ' + words.value.branchFirstUpperPlural + ' to archive',
                        'data-testid': 'bulk-archive-toggle',
                        onClick: () => { bulkArchiveMode.value = !bulkArchiveMode.value; if (!bulkArchiveMode.value) { checkedBranchKeys.value = []; checkedTagKeys.value = [] } }
                    },
                    () => h(Trash)
                ) : null
            ])
        },
        key: 'name'
    },
    {
        title: 'Schema',
        key: 'versionSchema',
        render: (row: any) => row.versionSchema ? row.versionSchema : 'Not set'
    },
    {
        title: '',
        key: 'archive',
        width: 50,
        render: archiveActionCell,
    }
]

const tagFields = computed(() => {
    return bulkArchiveMode.value ? [selectionColumn, ...tagBaseFields] : tagBaseFields
})

// TPF-78: "Archive selected" for one pane. One confirmation, then the selection in sequential
// calls of at most 200; one summary; what was not archived (failed, or never sent after a thrown
// call) stays selected.
async function runBulkArchive (which: 'branches' | 'tags') {
    const keysRef = which === 'branches' ? checkedBranchKeys : checkedTagKeys
    const paneRows = (): any[] => (which === 'branches' ? branches.value : tags.value) || []
    const keys = [...keysRef.value]
    if (!keys.length) return
    const rows = paneRows()
    const rowsByUuid = new Map<string, any>(rows.map((r: any) => [r.uuid, r]))
    const keySet = new Set(keys)
    const names = rows.filter((r: any) => keySet.has(r.uuid)).map((r: any) => r.name)
    const answer = await Swal.fire({
        title: 'Are you sure?',
        text: confirmText(names, words.value),
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, archive',
        cancelButtonText: 'No'
    })
    if (!answer.isConfirmed) { notify('error', 'Cancelled', 'Archive cancelled.'); return }
    bulkArchiveRunning.value = true
    const batches = chunk(keys)
    let sent = 0
    const results: BranchArchiveResult[] = []
    let unsent: string[] = []
    try {
        for (const batch of batches) {
            const r = await store.dispatch('archiveBranches', { branchUuids: batch, componentUuid: componentUuid })
            results.push(...r.results)
            sent += 1
        }
    } catch (err: any) {
        Swal.fire({ title: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
        unsent = unsentAfter(batches, sent)
    } finally {
        bulkArchiveRunning.value = false
    }
    if (results.length) {
        const s = summarizeOutcomes(results, rowsByUuid, words.value)
        notify(s.type, s.title, s.text)
    }
    keysRef.value = [...keepFailedSelected(results, paneRows()), ...unsent]
    if (!checkedBranchKeys.value.length && !checkedTagKeys.value.length) bulkArchiveMode.value = false
    const archived = results.filter((r) => r.outcome === 'ARCHIVED').map((r) => r.branchUuid)
    if (archived.includes(selectedBranchUuid.value) && mainBranch.value) selectBranch(mainBranch.value)
}

// "+ Create new action" inside the Local Rule modal sets this before
// opening the action-create modal so addOutputTrigger can attach the
// new (temp-uuid) entry back to the rule's outputEvents list. Local
// actions get a temp uuid client-side; the real uuid is assigned
// when the user hits Save Changes at the bottom of the tab.
const pendingActionAttachBranch = ref<null | 'true' | 'false'>(null)

function openCreateActionFromRule (branch: 'true' | 'false') {
    pendingActionAttachBranch.value = branch
    resetOutputTrigger()
    loadEnvTypes()
    showCreateOutputTriggerModal.value = true
}

async function addOutputTrigger () {
    // The four lock fields are only meaningful on a LOCK action, and the draft carries defaults
    // for them the whole time a form is open. Sending them regardless would persist a scope, a
    // level and a requirement on every rejection and notification -- noise in the stored JSONB
    // that reads like configuration. The backend drops them too; this keeps the payload honest.
    if (outputTrigger.value.type !== 'LOCK') {
        outputTrigger.value.lockScope = undefined as any
        outputTrigger.value.lockUnlockLevel = undefined as any
        outputTrigger.value.lockAttestationRequirement = undefined as any
        outputTrigger.value.lockReason = undefined as any
    }

    if (!updatedComponent.value.outputTriggers) {
        updatedComponent.value.outputTriggers = []
    }
    const outputTriggerToPush = commonFunctions.deepCopy(outputTrigger.value)
    // Map snapshotMode to the actual snapshot fields
    if (outputTriggerToPush.type === 'VDR_SNAPSHOT_ARTIFACT') {
        if (snapshotMode.value === 'APPROVAL') {
            outputTriggerToPush.snapshotLifecycle = null
        } else if (snapshotMode.value === 'LIFECYCLE') {
            outputTriggerToPush.snapshotApprovalEntry = null
        } else {
            outputTriggerToPush.snapshotApprovalEntry = null
            outputTriggerToPush.snapshotLifecycle = null
        }
        outputTriggerToPush.approvedEnvironment = null
    } else if (outputTriggerToPush.type === 'ADD_APPROVED_ENVIRONMENT') {
        outputTriggerToPush.snapshotApprovalEntry = null
        outputTriggerToPush.snapshotLifecycle = null
    } else {
        outputTriggerToPush.snapshotApprovalEntry = null
        outputTriggerToPush.snapshotLifecycle = null
        outputTriggerToPush.approvedEnvironment = null
    }

    const validation = validateOutputTrigger(outputTriggerToPush)
    if (!validation.valid) {
        notify('error', 'Validation Error', validation.error!)
        return
    }

    // VCS-required check for SCM-bound output triggers. Backend dispatcher
    // silently skips when neither the trigger override nor the component
    // carries a vcs — that's the right runtime behaviour for global events,
    // but here on the component editor it would mean a configured trigger
    // never fires with no signal to the user. Block save instead.
    const isSCMTrigger = outputTriggerToPush.type === 'EXTERNAL_VALIDATION' ||
        (outputTriggerToPush.type === 'INTEGRATION_TRIGGER' && selectedCiIntegration.value &&
            (selectedCiIntegration.value.type === 'GITHUB' || selectedCiIntegration.value.type === 'GITLAB'))
    if (isSCMTrigger && !outputTriggerToPush.vcs && !updatedComponent.value.vcs) {
        notify('error', 'VCS required',
            'This trigger needs a VCS Repository: either pick one as override on the trigger, or set a VCS on the component itself.')
        return
    }

    let isNewAction = false
    if (outputTriggerToPush.uuid) {
        // Check if trigger with this UUID already exists
        const existingIndex = updatedComponent.value.outputTriggers.findIndex((ot: any) => ot.uuid === outputTriggerToPush.uuid)
        if (existingIndex > -1) {
            // Replace existing trigger
            updatedComponent.value.outputTriggers[existingIndex] = outputTriggerToPush
        } else {
            // Add new trigger
            updatedComponent.value.outputTriggers.push(outputTriggerToPush)
            isNewAction = true
        }
    } else {
        // Add new trigger - generate temporary UUID for client-side tracking
        outputTriggerToPush.uuid = 'temp-' + Date.now() + '-' + crypto.randomUUID()
        updatedComponent.value.outputTriggers.push(outputTriggerToPush)
        isNewAction = true
    }

    // If this modal was opened from a rule's "+ Create new action" button,
    // attach the new action's uuid to the rule's outputEvents /
    // outputEventsOnFalse list. The temp uuid is what the rule references
    // until the user hits Save Changes; the backend rewrites both refs
    // and the trigger uuid in the same updateComponent call.
    if (isNewAction && pendingActionAttachBranch.value) {
        const target = pendingActionAttachBranch.value === 'true' ? 'outputEvents' : 'outputEventsOnFalse'
        const list: string[] = (inputTrigger.value as any)[target] || []
        if (!list.includes(outputTriggerToPush.uuid)) {
            ;(inputTrigger.value as any)[target] = [...list, outputTriggerToPush.uuid]
        }
    }
    pendingActionAttachBranch.value = null

    resetOutputTrigger()
    showCreateOutputTriggerModal.value = false
}

function editOutputTrigger (trigger: any) {
    outputTrigger.value = commonFunctions.deepCopy(trigger)
    // A LOCK action stored before these were set, or one whose defaults the backend applied,
    // comes back with nulls; show the defaults that are actually in force rather than an
    // empty radio group that looks like a choice nobody made.
    if (!outputTrigger.value.lockScope) outputTrigger.value.lockScope = 'BRANCH'
    if (!outputTrigger.value.lockUnlockLevel) outputTrigger.value.lockUnlockLevel = 'HUMAN'
    if (!outputTrigger.value.lockAttestationRequirement) outputTrigger.value.lockAttestationRequirement = 'ANY'
    if (!outputTrigger.value.lockReason) outputTrigger.value.lockReason = ''
    if (trigger.snapshotApprovalEntry) {
        snapshotMode.value = 'APPROVAL'
    } else if (trigger.snapshotLifecycle) {
        snapshotMode.value = 'LIFECYCLE'
    } else {
        snapshotMode.value = 'NONE'
    }
    loadEnvTypes()
    showCreateOutputTriggerModal.value = true
}

async function deleteOutputTrigger (uuid: string) {
    let inputTriggerIndex = -1
    if (updatedComponent.value.releaseInputTriggers && updatedComponent.value.releaseInputTriggers.length) { 
        inputTriggerIndex = updatedComponent.value.releaseInputTriggers.findIndex((rit: any) => rit.outputEvents.includes(uuid))
    }
    if (inputTriggerIndex > -1) {
        notify('error', 'Error', `Unable to delete because this action is used by one or more rules!`)
    } else {
        const triggerIndex = updatedComponent.value.outputTriggers.findIndex((ot: any) => ot.uuid === uuid)
        if (triggerIndex > -1) {
            updatedComponent.value.outputTriggers.splice(triggerIndex, 1)
        } else {
            notify('error', 'Error', `Error when deleting trigger!`)
        }
    }
}


function editInputTrigger (trigger: any) {
    inputTrigger.value = commonFunctions.deepCopy(trigger)
    celExpressionError.value = ''
    showCreateInputTriggerModal.value = true
}

// Quick-toggle helper bound to the per-row Enabled switch on the Local
// Rules table. Mutates updatedComponent only — persistence happens via
// the Save Changes button at the bottom of the tab, matching the rest
// of the editing surface (add / edit modal / delete all defer to the
// same button). Switch change shows up in hasTriggerChanges, which is
// what gates the button's visibility.
function toggleLocalInputTriggerEnabled (row: any, val: boolean) {
    if (!updatedComponent.value.releaseInputTriggers) return
    const idx = updatedComponent.value.releaseInputTriggers.findIndex((t: any) => t.uuid === row.uuid)
    if (idx < 0) return
    updatedComponent.value.releaseInputTriggers[idx] = {
        ...updatedComponent.value.releaseInputTriggers[idx],
        enabled: val
    }
}

async function addInputTrigger () {
    if (!updatedComponent.value.releaseInputTriggers) {
        updatedComponent.value.releaseInputTriggers = []
    }
    const inputTriggerToPush = commonFunctions.deepCopy(inputTrigger.value)
    
    // Validate input trigger
    celExpressionError.value = ''
    const validation = validateInputTrigger(inputTriggerToPush)
    if (!validation.valid) {
        if (validation.field === 'celExpression') {
            celExpressionError.value = validation.error
        } else {
            notify('error', 'Validation Error', validation.error!)
        }
        return
    }
    
    if (inputTriggerToPush.uuid) {
        // Check if trigger with this UUID already exists
        const existingIndex = updatedComponent.value.releaseInputTriggers.findIndex((ot: any) => ot.uuid === inputTriggerToPush.uuid)
        if (existingIndex > -1) {
            // Replace existing trigger
            updatedComponent.value.releaseInputTriggers[existingIndex] = inputTriggerToPush
        } else {
            // Add new trigger
            updatedComponent.value.releaseInputTriggers.push(inputTriggerToPush)
        }
    } else {
        // Add new trigger - generate temporary UUID for client-side tracking
        inputTriggerToPush.uuid = 'temp-' + Date.now() + '-' + crypto.randomUUID()
        updatedComponent.value.releaseInputTriggers.push(inputTriggerToPush)
    }
    resetInputTrigger()
    showCreateInputTriggerModal.value = false
}

async function deleteInputTrigger (uuid: string) {
    const triggerIndex = updatedComponent.value.releaseInputTriggers.findIndex((rit: any) => rit.uuid === uuid)
    if (triggerIndex > -1) {
        updatedComponent.value.releaseInputTriggers.splice(triggerIndex, 1)
    } else {
        notify('error', 'Error', `Error when deleting trigger!`)
    }
}

const dataTableUuidRowKey = (row: any) => row.uuid

// Local action columns — used for the editable component-owned table
// at the top of the Actions tab. No scope column (the table itself is
// the "local" section; the column was visual noise).
const outputTriggerTableFields: DataTableColumns<any> = [
    {
        key: 'name',
        title: 'Name'
    },
    {
        key: 'type',
        title: 'Type',
        render: (row: any) => {
            const label = outputEventTypeLabel(outputTriggerTypeOptions, row.type)
            const title = teaActionBadgeTitle(row)
            if (!title) return label
            return h('span', [label, ' ', h(NTag, { size: 'small', type: 'error', bordered: false, title, 'data-testid': 'tea-public-badge' }, () => 'PUBLIC')])
        }
    },
    {
        key: 'toReleaseLifecycle',
        title: 'Lifecycle to Change To',
        render: (row: any) => {
            const option = outputTriggerLifecycleOptions.find(opt => opt.value === row.toReleaseLifecycle)
            return option ? option.label : row.toReleaseLifecycle
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            const els: any[] = []
            if (isWritable.value) {
                els.push(h(NIcon, {
                    title: 'Edit Action',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => editOutputTrigger(row)
                }, () => h(Edit)))
                els.push(h(NIcon, {
                    title: 'Delete Action',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => deleteOutputTrigger(row.uuid)
                }, () => h(Trash)))
            }
            return els.length ? els : h('div', 'N/A')
        }
    }
]

// Policy-wide action columns — read-only display in the lower section
// of the Actions tab. No actions column (edits happen on the policy),
// no scope column (the table itself is the "policy-wide" section).
const outputTriggerTableFieldsReadOnly: DataTableColumns<any> = [
    {
        key: 'name',
        title: 'Name'
    },
    {
        key: 'type',
        title: 'Type',
        render: (row: any) => {
            const label = outputEventTypeLabel(outputTriggerTypeOptions, row.type)
            const title = teaActionBadgeTitle(row)
            if (!title) return label
            return h('span', [label, ' ', h(NTag, { size: 'small', type: 'error', bordered: false, title, 'data-testid': 'tea-public-badge' }, () => 'PUBLIC')])
        }
    },
    {
        key: 'toReleaseLifecycle',
        title: 'Lifecycle to Change To',
        render: (row: any) => {
            const option = outputTriggerLifecycleOptions.find(opt => opt.value === row.toReleaseLifecycle)
            return option ? option.label : row.toReleaseLifecycle
        }
    }
]

const inputTriggerTableFields: DataTableColumns<any> = [
    {
        key: 'enabled',
        title: 'Enabled',
        width: 90,
        render: (row: any) => {
            const checked = row.enabled !== false
            return h(NSwitch, {
                value: checked,
                disabled: !isWritable.value,
                'onUpdate:value': (v: boolean) => toggleLocalInputTriggerEnabled(row, v)
            })
        }
    },
    {
        key: 'name',
        title: 'Name'
    },
    {
        key: 'celExpression',
        title: 'Condition',
        render: (row: any) => {
            const els: any[] = []
            if (row.preconditionCelExpression) {
                els.push(h('div', { style: 'font-size: 12px; margin-bottom: 4px;' }, [
                    h('strong', { style: 'color: #555;' }, 'Precondition: '),
                    h('code', { style: 'font-size: 12px;' }, row.preconditionCelExpression)
                ]))
            }
            if (row.celExpression) {
                els.push(h('div', { style: 'font-size: 12px;' }, [
                    h('strong', { style: 'color: #555;' }, 'Condition: '),
                    h('code', { style: 'font-size: 12px;' }, row.celExpression)
                ]))
            } else {
                els.push(h(NAlert, { type: 'warning', style: 'font-size: 12px; margin-top: 4px;' }, {
                    default: () => 'No CEL expression — rule will not fire. Edit to add a condition.'
                }))
            }
            return h('div', els)
        }
    },
    {
        key: 'outputTriggers',
        title: 'Policy Actions',
        render: (row: any) => {
            const allOutputTriggers = [
                ...(updatedComponent.value.outputTriggers ?? []),
                ...(updatedComponent.value.approvalPolicyDetails?.globalOutputEvents ?? [])
            ]
            const nameOf = (uuids: string[]): string => (uuids || []).map((u: string) => {
                const ot = allOutputTriggers.find((x: any) => x.uuid === u)
                return ot ? ot.name : ''
            }).filter(Boolean).join(', ')
            const onTrue = nameOf(row.outputEvents)
            const onFalse = nameOf(row.outputEventsOnFalse)
            const els: any[] = []
            if (onTrue) els.push(h('div', { style: 'font-size: 12px;' }, [h('strong', 'When met: '), onTrue]))
            if (onFalse) els.push(h('div', { style: 'font-size: 12px; margin-top: 2px;' }, [h('strong', 'Else: '), onFalse]))
            if (!els.length) els.push(h('div', { style: 'font-size: 12px; color: #999;' }, '(no actions)'))
            return h('div', els)
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        render: (row: any) => {
            const els: any[] = []
            if (isWritable.value) {
                els.push(h(NIcon, {
                    title: 'Edit Rule',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => editInputTrigger(row)
                }, () => h(Edit)))
                els.push(h(NIcon, {
                    title: 'Delete Rule',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => deleteInputTrigger(row.uuid)
                }, () => h(Trash)))
            }
            return els.length ? els : h('div', 'N/A')
        }
    }
]


// 
// if (row.maxCriticalVulnerabilityCount > -1) factContent.push(h('li', `Maximum Critical Vulnerabilities: ${row.maxCriticalVulnerabilityCount}`))
// if (row.maxHighVulnerabilityCount > -1) factContent.push(h('li', `Maximum High Vulnerabilities: ${row.maxHighVulnerabilityCount}`))
// if (row.maxMediumVulnerabilityCount > -1) factContent.push(h('li', `Maximum Medium Vulnerabilities: ${row.maxMediumVulnerabilityCount}`))
// if (row.maxLowVulnerabilityCount > -1) factContent.push(h('li', `Maximum Low Vulnerabilities: ${row.maxLowVulnerabilityCount}`))
// if (row.maxUnassignedVulnerabilityCount > -1) factContent.push(h('li', `Maximum Unassigned Vulnerabilities: ${row.maxUnassignedVulnerabilityCount}`))
// if (row.maxLicensePolicyViolations > -1) factContent.push(h('li', `Maximum Licensing Policy Violaitons: ${row.maxLicensePolicyViolations}`))
// if (row.maxOperationalPolicyViolations > -1) factContent.push(h('li', `Maximum Operational Policy Violaitons: ${row.maxOperationalPolicyViolations}`))
// if (row.maxSecurityPolicyViolations > -1) factContent.push(h('li', `Maximum Security Policy Violaitons: ${row.maxSecurityPolicyViolations}`))



const users: Ref<any[]> = ref([])
async function loadUsers() {
    const usersRaw = await store.dispatch('fetchUsers', orguuid.value)
    users.value = usersRaw.map((ur: any) => {return {label: ur.name || ur.email, value: ur.uuid}} )
}

// ---- Durable ownership (RFC Phase 4 UI): read owner/ownership + set an owner ----
// Fetched via a DEDICATED query so a backend that predates these Pro fields (a CE
// mirror) fails only THIS query -> we hide the section, rather than breaking the
// shared component load.
const COMPONENT_OWNERSHIP_QUERY = gql`
    query componentOwnership($componentUuid: ID!) {
        component(componentUuid: $componentUuid) {
            uuid
            owner { ownerType ownerRef }
            # ownerType/ownerRef are selected on ownership too: an owner can come
            # from an org team-assignment rule, in which case the per-component
            # stored owner is null but the component IS owned.
            ownership { ownerType ownerRef status durable derived reason }
        }
    }`
// Owner points at a Team, not a permission group -- a team is who is
// accountable, a group is who has access, and they are separate entities now.
const GET_TEAMS_QUERY = gql`
    query getTeamsForOwner($org: ID!) { getTeams(org: $org) { uuid name status } }`
const componentOwnership = ref<any>(null)
const ownershipSupported = ref<boolean>(true)
// Every team the org has, INCLUDING archived ones. The picker's options are
// derived below rather than filtered here, because an archived team can still
// be the stored owner and has to stay visible.
const orgTeams = ref<any[]>([])
const ownerDraftType = ref<'TEAM' | 'USER'>('TEAM')
const ownerDraftRef = ref<string | null>(null)
// What the draft picker was SEEDED with — the comparison anchor for staging.
// Deliberately the seeded value rather than the raw stored owner: a stored
// ref that doesn't resolve to a picker option seeds null, and comparing the
// draft against the stored ref would then stage a clear the operator never
// asked for.
const ownerBaseline = ref<{ ownerType: 'TEAM' | 'USER', ownerRef: string } | null>(null)

/**
 * Owner edit staged in the picker, pending the shared Save Changes button:
 * 'set' when a (different) owner is picked, 'clear' when a seeded picker was
 * emptied while a stored owner exists (clearing hands the component back to
 * org team-assignment rules), 'none' otherwise.
 */
const stagedOwnerChange = computed<'none' | 'set' | 'clear'>(() => {
    if (!ownershipSupported.value) return 'none'
    const base = ownerBaseline.value
    if (ownerDraftRef.value) {
        return (base && base.ownerType === ownerDraftType.value && base.ownerRef === ownerDraftRef.value)
            ? 'none' : 'set'
    }
    // Empty picker stages a clear only when the TYPE still matches the
    // baseline: switching Team/User to browse auto-empties the ref, and
    // that browsing gesture must not stage anything.
    return (base && base.ownerType === ownerDraftType.value && componentOwnership.value?.owner?.ownerRef)
        ? 'clear' : 'none'
})

function resetOwnerDraft() {
    const base = ownerBaseline.value
    ownerDraftType.value = base?.ownerType || 'TEAM'
    ownerDraftRef.value = base?.ownerRef || null
}

/**
 * Type toggle handler: switching away empties the ref (a TEAM ref is not a
 * USER ref), but returning to the baseline type RE-SEEDS it. Always nulling
 * made the round trip Team -> User -> Team land on exactly the staged-clear
 * shape (empty ref + baseline type + stored owner), so a pure browsing
 * gesture staged a destructive clear that would ride along with any
 * unrelated Save Changes click.
 */
function onOwnerTypeChange(t: 'TEAM' | 'USER') {
    const base = ownerBaseline.value
    ownerDraftRef.value = (base && base.ownerType === t) ? base.ownerRef : null
}

// UNSET is the one ownership status that is a SUGGESTION rather than a fact:
// the backend fills ownerRef with a candidate team it picked and puts its pitch
// in `reason`. Every other status describes a real (or absent) owner. The owner
// label special-cases it so a suggested team is never printed as the owner.
const ownershipIsSuggestion = computed<boolean>(
    () => componentOwnership.value?.ownership?.status === 'UNSET')

/** The team reference this component is stored against, if any. */
const ownerTeamRef = computed<string | null>(() => {
    const o = componentOwnership.value?.owner
    return o?.ownerType === 'TEAM' && o?.ownerRef ? o.ownerRef : null
})

/**
 * Selectable teams, plus a labelled ghost for a stored owner that is no longer
 * selectable.
 *
 * Archived teams are not offered as NEW owners -- notification routing ignores
 * them, so picking one buys an owner that is immediately reported DEGRADED. But
 * dropping them outright is what made an archived owner render as no owner at
 * all: the label found nothing, the picker pre-select found nothing, and with
 * the status chip gone the block went silent about a component that IS owned.
 * withGhosts is the same shared helper the subscription editor's team picker
 * uses for the identical case, so the two cannot drift.
 */
const userGroups = computed<{ label: string, value: string }[]>(() => {
    const selectable = (orgTeams.value || [])
        .filter((t: any) => t && t.status !== 'INACTIVE')
        .map((t: any) => ({ label: t.name, value: t.uuid }))
    const referenced = ownerTeamRef.value ? [ownerTeamRef.value] : []
    return withGhosts(selectable, orgTeams.value || [], referenced,
        (t: any, uuid: string) => t ? `${t.name} (archived)` : `(deleted team) ${String(uuid).slice(0, 8)}`)
})

const ownerLabel = computed<string | null>(() => {
    // Fall back to the RESOLVED ownership when there is no per-component stored
    // owner: an org team-assignment rule can own a component without anything
    // being stored on it. Reading only `owner` left the block naming nobody for
    // a component that is genuinely owned -- "owned by whom?".
    // A suggestion is not an owner, so do NOT fall back to it: that would print
    // a team the backend merely proposed as though it already owned this.
    const resolved = componentOwnership.value?.ownership
    const o = componentOwnership.value?.owner?.ownerRef
        ? componentOwnership.value.owner
        : (resolved && !ownershipIsSuggestion.value ? resolved : null)
    if (!o || !o.ownerRef) return null
    const list = o.ownerType === 'TEAM' ? userGroups.value : users.value
    const hit = list.find((x: any) => x.value === o.ownerRef)
    // A stored TEAM ref always resolves now -- userGroups keeps a ghost for it --
    // so this is the genuinely unknown case: a user ref with no matching user, or
    // a team ref on a component whose team list failed to load. Printing the raw
    // uuid was the old behaviour; with the status chip and reason line gone it
    // would be the only thing on the block and would explain nothing.
    if (!hit) return null
    return `${hit.label} (${o.ownerType === 'TEAM' ? 'team' : 'user'})`
})

async function loadOwnership() {
    const uuid = componentData.value?.uuid
    if (!uuid) return
    try {
        const res = await graphqlClient.query({
            query: COMPONENT_OWNERSHIP_QUERY,
            variables: { componentUuid: uuid },
            fetchPolicy: 'network-only',
        })
        componentOwnership.value = res.data?.component || null
        ownershipSupported.value = true
        // Pre-select the stored owner in the picker -- but ONLY if it resolves to
        // an option. An archived or deleted owner does not, and naive-ui then
        // renders the raw uuid as the selected value: with the status chip gone
        // that uuid is the only thing on the block, sitting in an editable
        // control where it reads as a valid choice rather than a dangling
        // reference. Leaving the picker empty says the same thing honestly, and
        // Clear owner is still offered because a stored ref does exist.
        const o = componentOwnership.value?.owner
        if (o && o.ownerType && o.ownerRef) {
            ownerDraftType.value = o.ownerType
            const opts = o.ownerType === 'TEAM' ? userGroups.value : users.value
            ownerDraftRef.value = opts.some((x: any) => x.value === o.ownerRef) ? o.ownerRef : null
        } else {
            ownerDraftRef.value = null
        }
        ownerBaseline.value = ownerDraftRef.value
            ? { ownerType: ownerDraftType.value, ownerRef: ownerDraftRef.value }
            : null
    } catch {
        // Backend without the ownership fields (older / CE mirror) -> hide the section.
        ownershipSupported.value = false
    }
}

async function loadUserGroups() {
    try {
        const res = await graphqlClient.query({
            query: GET_TEAMS_QUERY,
            variables: { org: orguuid.value },
            fetchPolicy: 'network-only',
        })
        // Stored whole, archived teams included. The `userGroups` computed
        // decides what is SELECTABLE; an archived team still has to be
        // renderable when a component is already owned by it.
        orgTeams.value = (res.data?.getTeams || []).filter((g: any) => !!g)
    } catch {
        orgTeams.value = []
    }
}

// Owner set/clear rides the shared save() with the rest of the core
// settings (same UpdateComponentInput) — see stagedOwnerChange.

async function initLoad() {
    const compUuid = route.params.compuuid.toString()
    await store.dispatch('fetchBranches', compUuid)
    latestRefreshToken.value++
    // TPF-62: always a fresh read, never the store cache, so the form and the revision it is
    // saved against come from one read.
    const { component, revision } = await loadComponentForForm(graphqlClient as any, compUuid)
    store.commit('ADD_UPDATE_COMPONENT', component)
    const storeComponent = component
    revisionBaseline(revision)
    updatedComponent.value = commonFunctions.deepCopy(storeComponent)
    marketingVersionEnabled.value = updatedComponent.value.versionType === 'MARKETING'
    isComponent.value = updatedComponent.value.type === 'COMPONENT'
    const orgTerminology = myorg.value?.terminology
    const resolvedWords = commonFunctions.resolveWords(!isComponent.value ? false : true, orgTerminology)
    words.value = {
        branchFirstUpper: resolvedWords.branchFirstUpper,
        branchFirstUpperPlural: isComponent.value ? 'Branches' : (resolvedWords.branchFirstUpper + 's'),
        branch: resolvedWords.branch,
        componentFirstUpper: resolvedWords.componentFirstUpper,
        component: resolvedWords.component,
        componentsFirstUpper: resolvedWords.componentsFirstUpper
    }
    fetchVcsRepos()
    loadUsers()
    if (updatedComponent.value.kind === 'HELM') {
        fetchSecretsIfAllowed()
    }
    
    // Now that the branch list is loaded, a tag link opens the Tags tab.
    // Only on initial load, not when closing the settings modal.
    if (branchRouteId && !route.query.tab && !route.query.branchSettingsView) {
        const selectedBranch = store.getters.branchesOfComponent(compUuid).find((b: any) => b.uuid === branchRouteId)
        selectedTab.value = resolveComponentPageTab({
            branchUuid: branchRouteId,
            branchType: selectedBranch?.type,
            isComponent: isComponent.value
        })
    }
}

/**
 * Reload on a revision refusal (TPF-62): a fresh read of the form and its revision (which clears
 * the panel), and every baseline the settings modal compares against, as opening the page does.
 * The modal stays open on the current values.
 */
async function reloadComponentForm () {
    await refreshAfterDeviceSave()
    await loadOwnership()
    originalComponent.value = commonFunctions.deepCopy(updatedComponent.value)
    if (updatedComponent.value?.perspectiveDetails) {
        selectedPerspectives.value = updatedComponent.value.perspectiveDetails.map((p: any) => p.uuid)
        originalPerspectives.value = [...selectedPerspectives.value]
    }
}

/**
 * Force on a revision refusal (TPF-62): re-runs the refused save with the refusal's revision. A
 * second refusal re-renders the panel with the newer who and when; any other error was already
 * shown by the save it re-ran.
 */
let forcing = false
async function forceSave () {
    if (forcing) return
    forcing = true
    try {
        await forceRevision()
    } catch {
        // shown by the save it re-ran
    } finally {
        forcing = false
    }
}

async function handleTabSwitch(tabName: string) {
    // Check for unsaved trigger changes before switching tabs
    if (hasTriggerChanges.value) {
        const confirmed = await commonFunctions.confirmUnsavedChanges()
        if (!confirmed) {
            return
        }
        resetTriggers()
    }
    
    if (tabName === "outputTriggers") {
        await fetchCiIntegrations()
    } else if (tabName === "Admin Settings") {
        await fetchPerspectives()
    }
}

</script>

<style scoped lang="scss">
.icons {
    margin-left: 4px;
}
.apiKeyButtons {
    display: grid;
    grid-template-columns: 1fr 1fr;
    padding-top: 10px;
    padding-bottom: 10px;
}
.componentWrapper {
    display: grid;
    grid-template-columns: 0.9fr 1fr;
    grid-gap: 10px;
}
.branchList {
    display: grid;
    grid-template-columns: 4fr 2fr 24px;
    border-radius: 9px;
    div {
        border-style: solid;
        border-width: thin;
        border-color: #edf2f3;
        padding-left: 2px;
    }
    .branchDetails {
        background-color: #f7f7f7;
        grid-column: 1/5;
        overflow-wrap: break-word;
        cursor: default;
        .branchDetailContent div {
           border: none;
        }
        .editReleaseIcon {
            float: right;
        }
        .branchDetailsInnerHeader {
            margin-top: 7px;
            font-weight: bold;
        }
    }
}
.prList {
    display: grid;
    grid-template-columns: 4fr 2fr;
    border-radius: 9px;
    div {
        border-style: solid;
        border-width: thin;
        border-color: #edf2f3;
        padding-left: 2px;
    }
}
.branchPrList {
    display: grid;
    grid-template-columns: 24px 4fr 2fr 3fr 24px;
    border-radius: 9px;
    div {
        border-style: solid;
        border-width: thin;
        border-color: #edf2f3;
        padding-left: 2px;
    }
}

.branchList:hover {
    background-color: #d9eef3;
}
.branchHeader {
    background-color: #f9dddd;
    font-weight: bold;
}
.prHeader {
    background-color: #F9EBDD;
    font-weight: bold;
}
.etName {
    display: inline-block;
    width: 180px;
}

.inline {
    display: inline;
}
.coreSettingsActions {
    padding: 15px;
    background-color: #f5f5f5;
    border-radius: 8px;
    margin-bottom: 15px;
}
.versionSchemaBlock, .componentNameBlock {
    padding-top: 15px;
    padding-bottom: 15px;
    display: flex;
    flex-wrap: nowrap;
    align-items: center;
    gap: 12px;
    
    label {
        font-weight: bold;
        min-width: 250px;
        flex-shrink: 0;
    }
    input {
        flex: 1;
        min-width: 0;
    }
    .n-input {
        flex: 1;
        min-width: 200px;
        
        :deep(.n-input-wrapper) {
            padding-left: 12px;
            padding-right: 12px;
        }
        :deep(.n-input__input-el) {
            padding: 0;
        }
    }
    .n-select {
        flex: 1;
        min-width: 200px;
    }
    select {
        flex: 1;
        min-width: 200px;
    }
    span {
        flex: 1;
    }
    .versionIcon {
        flex-shrink: 0;
    }
    .accept {
        color: green;
    }
    .accept:hover {
        color: darkgreen;
    }
    .reject {
        color: red;
    }
    .reject:hover {
        color: darkred;
    }
}

.identifierBlock {
    padding-top: 15px;
    padding-bottom: 15px;
    label {
        display: block;
        font-weight: bold;
        width: 60%
    }
    .n-select {
        display: inline-block;
        width: 60%;
    }
    select {
        display: inline-block;
        width: 60%;
    }
    .accept {
        color: green;
    }
    .accept:hover {
        color: darkgreen;
    }
    .reject {
        color: red;
    }
    .reject:hover {
        color: darkred;
    }
}

.selectedBranch {
    background-color: #c4c4c4;
}
:deep(.selectedRow td){
    background-color: #f1f1f1 !important;
}
.selectedPr {
    background-color: #dedede;
}
.linkedVcsRepoBlock {
    margin-bottom: 10px;
}
projSettingsCollapse {
    margin-bottom: 105px;
}

.componentIconsAndSettings {
    margin-bottom: 5px;
}

.provenance {
    border-radius: 4px;
    padding: 0.6rem 0.9rem;
    border: 1px solid;
    font-size: 0.9em;
    code { background: rgba(0,0,0,0.05); padding: 0 4px; border-radius: 3px; }
}
.provenance-ok {
    background: #f4f8fc;
    border-color: #cfe0ee;
    color: #2c3e50;
}
.provenance-none {
    background: #fff7e6;
    border-color: #ffcf80;
    color: #6b4500;
}
.provenance-warn-bg {
    background: #fff7e6;
    border-color: #ffcf80;
    color: #6b4500;
}
.provenance-warn {
    margin-top: 0.4rem;
    color: #b25400;
}
.provenance-line { margin-bottom: 0; }

.dangerZone {
    margin-top: 32px;
    padding-top: 16px;
    border-top: 2px solid #e74c3c;
}
.dangerZoneHeader {
    color: #e74c3c;
    margin: 0 0 8px 0;
}
.dangerZoneCopy {
    color: var(--n-text-color-3, #666);
    font-size: 13px;
    margin-bottom: 12px;
}

</style>