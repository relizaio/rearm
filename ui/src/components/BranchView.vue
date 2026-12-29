<template>
    <div class="branchView" v-if="modifiedBranch && branchData && modifiedBranch.name && branchData.name && branchData.componentDetails && words.branchFirstUpper">
        <h5>
            {{ words.branchFirstUpper }}: {{ branchData.name }}
            <n-tooltip v-if="activeLock" trigger="hover" style="max-width: 460px;">
                <template #trigger>
                    <n-tag type="error" size="small" :bordered="false" style="margin-left: 8px; vertical-align: middle;">
                        <template #icon><n-icon><Lock/></n-icon></template>
                        locked
                    </n-tag>
                </template>
                <div>{{ activeLock.reason }}</div>
                <div style="margin-top: 6px;">
                    No version can be assigned and no release created on this
                    {{ words.branch }} until it is released, which needs
                    {{ activeLock.effectiveLevel === 'ADMIN' ? 'an admin'
                        : activeLock.effectiveLevel === 'HUMAN' ? 'a person' : 'any recognized principal' }}.
                </div>
                <div v-if="lockCauseCount" style="margin-top: 6px;">
                    Waiting on {{ lockCauseCount }} {{ lockCauseCount === 1 ? 'cause' : 'causes' }}.
                </div>
            </n-tooltip>
        </h5>
        <div class="branchControls">
            <div class="mainControls">
                <n-icon v-if="isWritable" @click="showCreateReleaseModal = true" class="clickable" title="Add Release" size="24" style="margin-left: 4px;">
                    <CirclePlus />
                </n-icon>
                <n-icon @click="openBranchSettings" class="clickable" :title="words.branchFirstUpper + ' Settings'" size="24" style="margin-left: 4px;">
                    <Tool />
                </n-icon>
                <n-icon v-if="activeLock && isAdmin" @click="releaseLockModalOpen = true" class="clickable"
                    title="Release lock" size="24" style="margin-left: 4px;">
                    <LockOpen />
                </n-icon>
                <n-icon @click="openNextVersionModal" class="clickable" title='Set Next Version' size="24" style="margin-left: 4px;">
                    <ArrowForward />
                </n-icon>
                <n-icon @click="onCreated" class="clickable" title="Refresh Releases" size="24" style="margin-left: 4px;">
                    <Refresh />
                </n-icon>
                <n-icon @click="showFeatureSetParticipationModal = true" class="clickable" :title="'Feature Sets Including This ' + words.branchFirstUpper" size="24" style="margin-left: 4px;">
                    <Eye />
                </n-icon>
                <n-icon v-if="isDocumentRelease(branchData.componentDetails)" @click="showReleaseReferencesModal = true" class="clickable" :title="'Links Of This ' + words.branchFirstUpper" size="24" style="margin-left: 4px;">
                    <Link />
                </n-icon>
            </div>
        </div>
        <n-modal
            v-model:show="releaseLockModalOpen"
            title="Release lock"
            preset="dialog"
            style="width: 620px;"
            :show-icon="false">
            <n-form label-placement="top">
                <p class="text-muted" v-if="activeLock">{{ activeLock.reason }}</p>
                <n-alert v-if="activeLock && activeLock.droppedCauses > 0" type="warning"
                    style="margin-bottom: 0.75rem; font-size: 13px;">
                    This lock had more causes than it keeps ({{ activeLock.droppedCauses }} dropped), so it
                    will not release itself however many are claimed. If those commits are still
                    unaccounted for, the rule will lock this {{ words.branch }} again on the next build.
                </n-alert>
                <n-form-item label="Reason" required>
                    <n-input v-model:value="releaseLockDraft.reason" placeholder="e.g. commits claimed"/>
                </n-form-item>
                <n-form-item>
                    <n-checkbox v-model:checked="releaseLockDraft.override">
                        Override — release without the requirement being met
                    </n-checkbox>
                    <template #feedback>
                        Recorded on the attestation that releases the lock, so an override is never
                        silent.
                    </template>
                </n-form-item>
                <n-space>
                    <n-button type="primary" :disabled="!releaseLockDraft.reason"
                        @click="releaseBranchLock">Release</n-button>
                    <n-button @click="releaseLockModalOpen = false">Cancel</n-button>
                </n-space>
            </n-form>
        </n-modal>
        <n-modal
            v-model:show="showCreateReleaseModal"
            title="Add New Release"
            preset="dialog"
            :show-icon="false"
            style="width: 90%"
        >
            <create-release
                            class="addRelease"
                            :orgProp="branchData.org"
                            :inputBranch="branchData.uuid"
                            :inputType="branchData.componentDetails.type"
                            :disallowPlaceholder="true"
                            @createdRelease="showCreateReleaseModal = false" />
        </n-modal>
        <n-modal
            v-model:show="showFeatureSetParticipationModal"
            preset="dialog"
            :show-icon="false"
            style="width: 90%"
        >
            <feature-set-participation
                mode="branch"
                :branchUuid="branchData.uuid"
                :branchName="branchData.name"
                :componentName="branchData.componentDetails.name"
            />
        </n-modal>
        <n-modal
            v-model:show="showReleaseReferencesModal"
            preset="dialog"
            :show-icon="false"
            style="width: 90%"
        >
            <release-references-panel
                :branch-uuid="branchData.uuid"
                :org-uuid="branchData.org"
                :component="branchData.componentDetails"
                :writable="isWritable"
            />
        </n-modal>
        <n-modal
            v-model:show="showBranchSettingsModal"
            preset="dialog"
            :show-icon="false"
            style="width: 90%"
            @update:show="handleBranchSettingsClose"
        >
            <h3>{{ words.branchFirstUpper }} Settings for {{ branchData.name }} of {{ branchData.componentDetails.name }}</h3>
            <div class="branchNameBlock">
                <label id="branchNameLabel" for="branchName">{{ words.branchFirstUpper }} Name</label>
                <n-input  v-if="isWritable" v-model:value="modifiedBranch.name" />
                <n-input v-if="!isWritable" type="text" :value="branchData.name" readonly/>
            </div>
            <div class="versionSchemaBlock">
                <label id="branchVersionSchemaLabel" for="branchVersionSchema">{{ words.branchFirstUpper }} Version Schema</label>
                <n-select
                    v-if="isWritable"
                    v-model:value="modifiedBranch.versionSchema"
                    tag
                    filterable
                    :placeholder="'Select version schema for ' + words.branchFirstUpper"
                    :options="branchData.type === 'BASE' ? constants.VersionTypes : constants.BranchVersionTypes" />
                <n-input
                    v-if="isWritable && modifiedBranch.versionSchema === 'custom_version'"
                    v-model:value="customBranchVersionSchema"
                    placeholder="Custom Version Schema" />
                <n-input v-if="!isWritable" type="text" name="versionSchema" :value="modifiedBranch.versionSchema" readonly/>
            </div>
            <div class="versionSchemaBlock" v-if="marketingVersionEnabled">
                <label id="branchVersionSchemaLabel" for="branchVersionSchema">{{ words.branchFirstUpper }} Marketing Version Schema</label>
                <n-input v-if="isWritable" v-model:value="modifiedBranch.marketingVersionSchema" />
                <n-input v-else type="text" name="marketingVersionSchema" :value="modifiedBranch.marketingVersionSchema" readonly/>
            </div>
            <div class="versionMetadataBlock" v-if="false && branchData.componentDetails.type === 'PRODUCT'">
                <label id="branchVersionMetadataLabel" for="branchVersionMetadata">Generated Version Metadata</label>
                <n-input v-if="isWritable" id="branchVersionMetadata" v-model:value="modifiedBranch.metadata" />
                <n-input v-else type="text" id="versionMetadata" name="versionMetadata" :value="modifiedBranch.metadata" readonly/>
            </div>
            <div class="branchTypeBlock">
                <label id="branchTypeMetadataLabel">{{ words.branchFirstUpper }} Type</label>
                <n-select
                    v-if="isWritable && branchData.type !== 'BASE'"
                    id="branchType"
                    v-model:value="modifiedBranch.type"
                    :options="branchSelectOptions" 
                />
                <n-tag v-else-if="branchData.type === 'BASE'" type="success" :bordered="false">{{ branchData.type }}</n-tag>
                <n-input v-else class="w-25" type="text" :value="branchData.type" readonly/>
            </div>
            <div class="findingAnalyticsParticipationBlock">
                <label>
                    Finding Analytics Participation
                    <n-tooltip trigger="hover">
                        <template #trigger>
                            <n-icon size="16" style="cursor: help; margin-left: 4px;">
                                <QuestionMark />
                            </n-icon>
                        </template>
                        When set to "EXCLUDED", this {{ words.branch }} will not be included in any finding analytics aggregations, <br/>
                        including component, product, organization or perspective totals, including home page dashboard.
                    </n-tooltip>
                </label>
                <n-select v-if="isWritable" :options="[{label: 'INCLUDED', value: 'INCLUDED'}, {label: 'EXCLUDED', value: 'EXCLUDED'}]" v-model:value="modifiedBranch.findingAnalyticsParticipation" />
                <n-input v-else type="text" :value="modifiedBranch.findingAnalyticsParticipation || 'INCLUDED'" readonly/>
            </div>
            <div class="linkedVcsRepoBlock" v-if="branchData.componentDetails.type === 'COMPONENT'">
                <label>Linked VCS Repository</label>
                <n-select v-if="isWritable" :options="vcsRepos" v-model:value="modifiedBranch.vcs" />
                <span v-if="!isWritable && modifiedBranch.vcsRepositoryDetails && modifiedBranch.vcsRepositoryDetails.uuid">{{ (modifiedBranch.vcsRepositoryDetails.name === modifiedBranch.vcsRepositoryDetails.uri) ? modifiedBranch.vcsRepositoryDetails.name : modifiedBranch.vcsRepositoryDetails.name + ' - ' + modifiedBranch.vcsRepositoryDetails.uri }}</span>
                <span v-if="!isWritable && !modifiedBranch.vcsRepositoryDetails">Not Set</span>
            </div>
            <div class="vcsBranchBlock" v-if="branchData.componentDetails.type === 'COMPONENT' && modifiedBranch.vcsRepositoryDetails && modifiedBranch.vcsRepositoryDetails.uuid">
                <label for="vcsBranch">VCS Branch</label>
                <n-input v-if="isWritable" id="vcsBranch" v-model:value="modifiedBranch.vcsBranch" />
                <n-input v-else type="text" id="vcsBranch" name="vcsBranch" :value="modifiedBranch.vcsBranch" readonly/>
            </div>
            <n-button
                v-if="isWritable && modifiedBranch && !modifiedBranch.vcs && !isLinkVcsRepo && branchData.componentDetails === 'COMPONENT'"
                @click="isLinkVcsRepo = true">
                Link VCS Repository
            </n-button>
                <link-vcs
                                v-if="isLinkVcsRepo"
                                id="branch_link_vcs_to_branch"
                                :branchUuid="branchData.uuid"
                                :orgprop="modifiedBranch.org"
                                @linkVcsRepo="linkVcsRepo"

                />
            <div v-if="branchData.componentDetails.type === 'PRODUCT'" class="autoIntegrateBlock">
                <label id="autoIntegrateLabel">Auto Integrate </label>
                <n-select v-if="isWritable" :options="[{label: 'ENABLED', value: 'ENABLED'}, {label: 'DISABLED', value: 'DISABLED'}]" v-model:value="modifiedBranch.autoIntegrate" />
                <n-input v-else type="text" :value="modifiedBranch.autoIntegrate" readonly/>
            </div>
            <div class="dependencyPatternsBlock mt-3" v-if="branchData.componentDetails.type === 'PRODUCT'">
                <p>
                    <strong>Dependency Patterns </strong>
                    <n-tooltip trigger="hover">
                        <template #trigger>
                            <n-icon size="16" style="cursor: help;">
                                <QuestionMark />
                            </n-icon>
                        </template>
                        Name patterns use Java regex on the component name to automatically match components as dependencies. E.g., ^myapp-.* matches all components starting with "myapp-". Property patterns match the properties of a component's repository exactly.
                    </n-tooltip>
                    <n-icon v-if="isWritable" class="clickable"
                        @click="addDependencyPattern" title="Add Name Pattern" size="20" style="margin-left: 4px; vertical-align: middle;">
                        <CirclePlus />
                    </n-icon>
                    <n-icon v-if="isWritable && propertyKeysAllowed" class="clickable" data-testid="add-property-pattern"
                        @click="openPropertyPatternDrawer(null)" title="Add Property Pattern" size="20" style="margin-left: 4px; vertical-align: middle;">
                        <Tags />
                    </n-icon>
                </p>
                <PropertyPatternDrawer
                    :show="showPropertyPatternDrawer"
                    :pattern="propertyPatternDrawerPattern"
                    :stored-patterns="branchData.dependencyPatterns || []"
                    :keys="propertyKeys"
                    :conditions-editable="propertyPatternDrawerEditable"
                    :org-uuid="orguuid"
                    :confirm-fn="confirmMatchCount"
                    @apply="applyPropertyPattern"
                    @close="showPropertyPatternDrawer = false"
                />

                <div v-if="modifiedBranch.dependencyPatterns && modifiedBranch.dependencyPatterns.length">
                    <n-data-table :data="modifiedBranch.dependencyPatterns" :columns="patternTableFields" :row-key="(row: any) => row.uuid" />
                </div>
                <div v-else class="text-muted" style="font-size: 0.9em; color: #666;">
                    No dependency patterns configured. Add patterns to automatically include matching components.
                </div>
            </div>
            <div class="effectiveDependenciesBlock mt-3" v-if="branchData.componentDetails.type === 'PRODUCT'">
                <p>
                    <strong>Dependencies </strong>
                    <n-tooltip trigger="hover">
                        <template #trigger>
                            <n-icon size="16" style="cursor: help;">
                                <QuestionMark />
                            </n-icon>
                        </template>
                        Shows all dependencies including pattern-matched and manual ones. Use the buttons below to add dependencies or configure patterns above.
                    </n-tooltip>
                    <n-icon v-if="isWritable" class="clickable"
                        @click="showAddComponentModal = true" title="Add Dependency" size="20" style="margin-left: 4px; vertical-align: middle;">
                        <CirclePlus />
                    </n-icon>
                    <n-icon v-if="isWritable && branchData.autoIntegrate === 'ENABLED' && modifiedBranch.autoIntegrate === 'ENABLED'" :class="autoIntegrateInFlight ? '' : 'clickable'"
                        @click="triggerAutoIntegrate"
                        :title="autoIntegrateInFlight ? 'Auto Integrate in progress...' : 'Trigger Auto Integrate'"
                        size="20"
                        :style="{ 'margin-left': '4px', 'vertical-align': 'middle',
                                  opacity: autoIntegrateInFlight ? 0.5 : 1,
                                  cursor: autoIntegrateInFlight ? 'not-allowed' : undefined }">
                        <TrendingUp />
                    </n-icon>
                    <n-icon v-if="isWritable && branchData.autoIntegrate === 'ENABLED' && modifiedBranch.autoIntegrate === 'ENABLED' && autoIntegrateSupported === true"
                        :class="autoIntegratePreviewInFlight ? '' : 'clickable'"
                        @click="previewAutoIntegrate"
                        :title="autoIntegratePreviewInFlight ? 'Preview in progress...' : 'Preview Auto Integrate (dry run: nothing is created)'"
                        size="20"
                        data-testid="auto-integrate-preview-trigger"
                        :style="{ 'margin-left': '4px', 'vertical-align': 'middle',
                                  opacity: autoIntegratePreviewInFlight ? 0.5 : 1,
                                  cursor: autoIntegratePreviewInFlight ? 'not-allowed' : undefined }">
                        <ListSearch />
                    </n-icon>
                </p>
                <!-- The preview sits under the Dependencies heading whose icon opened it, above the table it explains. -->
                <AutoIntegratePreviewPanel v-if="autoIntegratePanelVisible && autoIntegrateEvaluation"
                    :evaluation="autoIntegrateEvaluation" :words="words"
                    :component-href="autoIntegrateComponentHref" :release-href="autoIntegrateReleaseHref"
                    @close="autoIntegratePreview.closePanel()" />
                <div v-if="modifiedBranch.effectiveDependencies && modifiedBranch.effectiveDependencies.length">
                    <n-data-table :data="dependencyGroups.software" :columns="effectiveDepTableFields" :row-key="(row: any) => row.component?.uuid" :row-class-name="getRowClassName" />
                    <!-- A board's document components, which a target's base branch carries from before the board
                         owned them (task 36d0549e): collapsed at the end, each linking to its component page. -->
                    <n-collapse v-if="dependencyGroups.documents.length" class="documentDependencies">
                        <n-collapse-item :title="`Documents (${dependencyGroups.documents.length})`" name="documents">
                            <div v-for="d in dependencyGroups.documents" :key="d.component?.uuid" class="documentDependency">
                                <router-link :to="{ name: 'ComponentsOfOrg', params: { orguuid: branchData.org, compuuid: d.component?.uuid } }">
                                    {{ d.component?.name }}
                                </router-link>
                            </div>
                        </n-collapse-item>
                    </n-collapse>
                </div>
                <div v-else class="empty-state">
                    <p style="text-align: center; padding: 40px; color: #999;">
                        <n-icon size="48" style="opacity: 0.3; margin-bottom: 10px;">
                            <Package />
                        </n-icon>
                        <br />
                        <strong>No dependencies configured</strong>
                        <br />
                        <span style="font-size: 0.9em;">
                            Add dependencies using the buttons above, or configure dependency patterns to automatically match components.
                        </span>
                    </p>
                </div>
            </div>
            <n-modal
                v-model:show="showAddComponentModal"
                preset="dialog"
                :show-icon="false"
                style="width: 70%"
            >
                <add-component
                                :orgProp="branchData.org"
                                :addExtOrg=false
                                :excludePullRequests=true    
                                :requireBranch=true
                                :showTypeSelector=true
                                :excludeComponents="[branchData.component]"
                                @addedComponent="addedComponent" />
            </n-modal>
            <n-modal
                v-model:show="showEditComponentModal"
                preset="dialog"
                :show-icon="false"
                style="width: 90%"
            >
                <add-component
                                :orgProp="branchData.org"
                                :addExtOrg=true
                                :inputBranch=editableDependency.editCompBranch
                                :inputProj=editableDependency.editCompProj
                                :inputStatus=editableDependency.editCompStatus
                                :inputRelease=editableDependency.editCompRelease
                                @addedComponent="editedComponent" />
            </n-modal>
            <div class="branchSettingsActions" v-if="hasBranchSettingsChanges && isWritable" style="margin-top: 20px;">
                <n-space>
                    <n-button type="success" @click="saveModifiedBranch">
                        <template #icon>
                            <n-icon><Check /></n-icon>
                        </template>
                        Save Changes
                    </n-button>
                    <n-button type="warning" @click="resetBranchSettings">
                        <template #icon>
                            <n-icon><X /></n-icon>
                        </template>
                        Reset Changes
                    </n-button>
                </n-space>
            </div>
        </n-modal>
        
        <n-data-table :data="itemsForList" :columns="releaseFields" :row-key="releaseRowkey"  @update:checked-row-keys="handleComparison" v-model:checked-row-keys="releasesToCompare"/>
        <div class="branchReleaseBlock">
            <n-pagination
                v-if="rows > perPage"
                v-model:page="currentPage"
                v-model:page-size="perPage"
                show-size-picker
                :page-sizes="[25, 50, 100]"
                :page-count="Math.ceil(rows / perPage)"
            ></n-pagination>
            <n-modal 
                style="min-height: 95vh; background-color: white;" 
                v-model:show="showReleaseModal"
                preset="dialog"
                :show-icon="false"
                :on-after-leave="closeReleaseModal">
                <release-view :uuidprop="showReleaseUuid" @closeRelease="closeReleaseModal" @navigate="showRelease" />
            </n-modal>
        </div>
        <n-modal
            v-model:show="showReleaseComparisonModal" 
            :on-after-leave="resetComparison"
            title="Side-By-Side Release Comparison"
            preset="dialog"
            :show-icon="false" >
            <side-by-side
                comparisonTypeLeftIn="release"
                :instanceLeft="releasesToCompare[0]"
                comparisonTypeRightIn="release"
                :instanceRight="releasesToCompare[1]"/>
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
        <n-modal
            v-model:show="showSetNextVersionModal"
            :title="'Set Next Version For ' + words.branchFirstUpper + ': ' + branchData.name"
            preset="dialog"
            :show-icon="false" >
            <n-form>
                <n-form-item :label=" currentNextVersion == null ? 'Set Next Version' : 'Current Next Version is: ' + currentNextVersion">
                    <n-input
                        v-model:value="nextVersion"
                        required
                        placeholder="Enter Next Version" 
                    />
                </n-form-item>
                <n-button type="success" @click="setNextVersion">Create</n-button>
            </n-form>
        </n-modal>
        
        <!-- Pattern Preview Modal -->
        <n-modal
            v-model:show="showPatternPreviewModal"
            title="Pattern Preview"
            preset="dialog"
            style="width: 70%"
        >
            <div class="pattern-preview">
                <p>Components matching the pattern:</p>
                <n-data-table 
                    :data="patternPreviewData" 
                    :columns="previewTableFields" 
                    :row-key="(row: any) => row.component?.uuid" 
                />
            </div>
        </n-modal>
        
        <vulnerability-modal
            v-model:show="showDetailedVulnerabilitiesModal"
            :component-name="selectedReleaseForModal?.componentDetails?.name || branchData.componentDetails?.name || ''"
            :version="selectedReleaseForModal?.version || ''"
            :data="detailedVulnerabilitiesData"
            :loading="loadingVulnerabilities"
            :artifacts="currentReleaseArtifacts"
            :org-uuid="currentReleaseOrgUuid"
            :dtrack-project-uuids="currentDtrackProjectUuids"
            :release-uuid="selectedReleaseForModal?.uuid || ''"
            :branch-uuid="branchData.uuid || ''"
            :branch-name="branchData.name || ''"
            :component-uuid="branchData.componentDetails?.uuid || ''"
            :component-type="branchData.componentDetails?.type || ''"
            :artifact-view-only="false"
            :initial-severity-filter="currentSeverityFilter"
            :initial-type-filter="currentTypeFilter"
            :can-import-vex="canImportVexHere"
            @refresh-data="handleRefreshVulnerabilityData"
        />
    </div>
</template>

<script lang="ts">
export default {
    name: 'BranchView'
}
</script>
<script lang="ts" setup>
import { ComputedRef, computed, Ref, reactive, ref, h, watch, nextTick } from 'vue'
import { useStore } from 'vuex'
import { useRoute, useRouter, RouterLink } from 'vue-router'
import { NAlert, NButton, NCheckbox, NCollapse, NCollapseItem, NForm, NFormItem, NInput, NModal, NPagination, NPopover, NSelect, NotificationType, useNotification, SelectOption, NDataTable, NIcon, NSpace, NSpin, NTag, NTooltip, DataTableColumns, NSelect as NSelectComponent, NDropdown} from 'naive-ui'
import AddComponent from './AddComponent.vue'
import CreateRelease from './CreateRelease.vue'
import ReleaseView from './ReleaseView.vue'
import SideBySide from './SideBySide.vue'
import LinkVcs from './LinkVcs.vue'
import FeatureSetParticipation from './FeatureSetParticipation.vue'
import ReleaseReferencesPanel from './ReleaseReferencesPanel.vue'
import { isDocumentRelease } from '@/utils/releaseReferences'
import AutoIntegratePreviewPanel from './AutoIntegratePreviewPanel.vue'
import PropertyPatternDrawer from './PropertyPatternDrawer.vue'
import { PatternChangeKind, autoIntegratePromptNeeded, autoIntegratePromptText, firstPatternError, isPropertyPattern, matchedByText, newPropertyPatternDraft, patternChangeKind, summaryText } from '@/utils/propertyPatterns'
import { REPOSITORY_PROPERTY_KEYS_QUERY } from '@/utils/propertyPatternQueries'
import commonFunctions from '../utils/commonFunctions'
import { componentPageWritable } from '@/utils/componentWrite'
import gql from 'graphql-tag'
import graphqlClient from '../utils/graphql'
import graphqlQueries from '../utils/graphqlQueries'
import { Edit, Eye, X, QuestionMark, CirclePlus, Tool, ArrowForward, LayoutColumns, Filter, Copy, Trash, Check, TrendingUp, Package, Refresh, Lock, LockOpen, ListSearch, Link, Tags } from '@vicons/tabler'
import constants from '@/utils/constants'
import { ReleaseVulnerabilityService } from '@/utils/releaseVulnerabilityService'
import VulnerabilityModal from '@/components/VulnerabilityModal.vue'
import { isDtrackConfiguredForOrg, getReleaseScanStatus } from '@/utils/releaseScanStatus'
import { renderVulnerabilityCells, renderViolationCells } from '@/utils/releaseScanCells'
import Swal from 'sweetalert2'
import { splitDocumentDependencies } from '@/utils/agentDocumentsView'
import { SwalData } from '@/utils/commonFunctions'
import { canWriteFindingAnalysis } from '@/utils/assessmentFields'
import { useAutoIntegratePreview, triggerNotice } from '@/utils/autoIntegratePreview'
import { AutoIntegrateInclusion, INCLUSION_COLUMN_TITLE, INCLUSION_HELP_TEXT, INCLUSION_OPTIONS, InclusionCellKind, effectiveInclusion, inclusionCell, manualEntryOf } from '@/utils/autoIntegrateInclusion'

async function loadEnvironmentTypes (org: string) {
    let etypesResponse = await graphqlClient.query({
        query: gql`
            query environmentTypes($orgUuid: ID!) {
                environmentTypes(orgUuid: $orgUuid, includeBuiltIn: false)
            }
            `,
        variables: { orgUuid: org }
    })
    return [''].concat(etypesResponse.data.environmentTypes)
        .map((x: string) => {return {label: x, value: x}})
}
const props = defineProps<{
    branchUuidProp: String,
    prnumberprop: String
}>()
const emit = defineEmits(['addedComponentBranch'])


const store = useStore()
const route = useRoute()
const router = useRouter()
const notification = useNotification()

const notify = async function (type: NotificationType, title: string, content: string) {
    notification[type]({
        content: content,
        meta: title,
        duration: 3500,
        keepAliveOnHover: true
    })
}

const orguuid = route.params.orguuid.toString()
const myUser = store.getters.myuser
const myorg: ComputedRef<any> = computed((): any => store.getters.myorg)

// Drives the per-row pending badge: when DTrack isn't wired up we fall
// straight through to the existing vulnerability/violation circles instead
// of pretending those columns are pending.
const dtrackConfigured: Ref<boolean> = ref(false)
isDtrackConfiguredForOrg(orguuid).then((c) => { dtrackConfigured.value = c })

const branchUuid: Ref<string> = ref(props.branchUuidProp ? props.branchUuidProp.toString() : route.params.branchuuid ? route.params.branchuuid.toString() : '')

const isLinkVcsRepo = ref(false)

const showBranchSettingsModal: Ref<boolean> = ref(false)

// branchSettingsView route param is handled after onCreated completes
const showSetNextVersionModal: Ref<boolean> = ref(false)
const showAddComponentModal: Ref<boolean> = ref(false)
const showEditComponentModal: Ref<boolean> = ref(false)
const showCreateReleaseModal: Ref<boolean> = ref(false)
const showFeatureSetParticipationModal: Ref<boolean> = ref(false)
const showReleaseReferencesModal: Ref<boolean> = ref(false)
const showPatternPreviewModal: Ref<boolean> = ref(false)
const patternPreviewData: Ref<any[]> = ref([])
const selectNewVcsRepo = ref(false)


const compareMode = ref(false)
const autoIntegrateInFlight = ref(false)
const autoIntegratePreview = useAutoIntegratePreview(branchUuid)
const { supported: autoIntegrateSupported, inFlight: autoIntegratePreviewInFlight, evaluation: autoIntegrateEvaluation, panelVisible: autoIntegratePanelVisible } = autoIntegratePreview
const comparisonCheckboxes: Ref<any> = ref({})
const showReleaseComparisonModal = ref(false)

const releasesToCompare: Ref<string[]> = ref([])

const branchData: ComputedRef<any> = computed((): any => {
    return store.getters.branchById(branchUuid.value)
})
const marketingVersionEnabled: ComputedRef<boolean> = computed((): any => {
    return branchData.value.componentDetails.versionType === 'MARKETING'
})
const modifiedBranch: Ref<any> = ref({})
// Software in the dependency table; a board's document components in a collapsed group after it.
const dependencyGroups = computed(() => splitDocumentDependencies(modifiedBranch.value?.effectiveDependencies))
const originalBranch: Ref<any> = ref({})
const customBranchVersionSchema = ref('')

const myPerspective: ComputedRef<string> = computed((): string => store.getters.myperspective)

/**
 * The active lock on this branch, if any. A branch lock refuses version assignment and release
 * creation here while leaving the rest of the component working, so the page it applies to is the
 * page that has to say so -- a build failing with "branch is locked" is otherwise the first anyone
 * hears of it.
 */
const activeLock: ComputedRef<any> = computed((): any =>
    (branchData.value?.locks || []).find((l: any) => l.status === 'ACTIVE') || null)

const lockCauseCount: ComputedRef<number> = computed((): number => {
    if (!activeLock.value) return 0
    return (activeLock.value.causes || []).length + (activeLock.value.droppedCauses || 0)
})

const isAdmin: ComputedRef<boolean> = computed((): boolean =>
    commonFunctions.isAdmin(orguuid, myUser))

const releaseLockModalOpen = ref(false)
const releaseLockDraft = reactive({ reason: '', override: false })

const releaseBranchLock = async () => {
    try {
        await store.dispatch('releaseLock', {
            orgUuid: branchData.value.org,
            lockUuid: activeLock.value.uuid,
            reason: releaseLockDraft.reason,
            override: releaseLockDraft.override
        })
        notify('success', 'Released', 'Recorded as an attestation.')
        releaseLockModalOpen.value = false
        await store.dispatch('fetchBranch', branchUuid.value)
    } catch (e: any) {
        notify('error', 'Could not release', commonFunctions.extractGraphQLErrorMessage(e))
    }
}

const isWritable : ComputedRef<boolean> = computed((): boolean => componentPageWritable(myUser?.permissions?.permissions, orguuid, myPerspective.value, branchData.value?.component))
// FDAW-175 3.9 (b): the findings list's Import VEX opener, for a user who may write finding analyses and edit here.
const canImportVexHere: ComputedRef<boolean> = computed((): boolean =>
    canWriteFindingAnalysis(Object.values(myUser?.permissions?.permissions || {}), currentReleaseOrgUuid.value) && isWritable.value)

const showReleaseModal: Ref<boolean> = ref(false)
const showReleaseUuid: Ref<string> = ref('')

// Initialize release modal from URL query parameter
if (route.query.release) {
    showReleaseUuid.value = route.query.release as string
    showReleaseModal.value = true
}

// Router navigations that only change ?release= no longer remount the view
// (router-view keys on path), so apply them here. showRelease/close write
// the URL via history.replaceState, which vue-router never sees — so this
// watcher fires exclusively for real navigations (deep links from other
// components, browser back/forward), never for local open/close.
watch(() => route.query.release, (rel) => {
    if (typeof rel === 'string' && rel) {
        if (rel !== showReleaseUuid.value || !showReleaseModal.value) {
            showReleaseUuid.value = rel
            showReleaseModal.value = true
        }
    } else if (showReleaseModal.value) {
        // Param removed by a navigation: mirror the old remount, which
        // came back without the modal.
        showReleaseModal.value = false
        showReleaseUuid.value = ''
    }
})
const showRelease = function(uuid: string) {
    showReleaseUuid.value = uuid
    showReleaseModal.value = true
    
    // Update URL without triggering Vue Router navigation
    const newQuery = new URLSearchParams(window.location.search)
    newQuery.set('release', uuid)
    const newUrl = `${window.location.pathname}?${newQuery.toString()}`
    window.history.replaceState({}, '', newUrl)
}

const closeReleaseModal = function() {
    showReleaseModal.value = false
    showReleaseUuid.value = ''
    
    // Remove release parameter from URL without triggering Vue Router navigation
    const newQuery = new URLSearchParams(window.location.search)
    newQuery.delete('release')
    const newUrl = newQuery.toString() ? `${window.location.pathname}?${newQuery.toString()}` : window.location.pathname
    window.history.replaceState({}, '', newUrl)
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

async function triggerAutoIntegrate () {
    // The mutation is not idempotent: autoIntegrateFeatureSetOnDemand gathers each dependency's
    // latest release, checks whether a matching product release already exists, and creates one if
    // not. That check-then-act takes no lock server-side, so two in-flight calls can both find
    // nothing and both create a product release. The button is a plain icon with no built-in
    // disabled state, so without this a double-click sends two mutations.
    //
    // This guard closes the double-click, NOT the race. It is per component instance: two tabs on
    // the same branch, two operators, or any API caller still get two concurrent mutations and two
    // product releases. Closing it properly needs a lock or an idempotency key server-side; this
    // only stops the client from being the one to cause it.
    if (autoIntegrateInFlight.value) return
    autoIntegrateInFlight.value = true
    try {
        let result: { release: any, evaluation: any }
        try {
            result = await autoIntegratePreview.runTrigger(graphqlClient)
        } catch (e: any) {
            notify('error', 'Auto Integrate Failed', commonFunctions.extractGraphQLErrorMessage(e))
            // A failure does not mean nothing happened: the mutation is not idempotent, and a
            // timeout after the release was committed is indistinguishable here from one before
            // it. Refresh the RELEASE LIST so it is already correct when this modal closes, rather
            // than staying stale until something else fetches.
            //
            // Deliberately not onCreated(): that reassigns modifiedBranch from branchData, i.e.
            // resets this modal's edit form. On the error path the modal stays open, so that would
            // silently discard unsaved settings edits -- the very loss handleBranchSettingsClose
            // exists to make the operator confirm. fetchReleases feeds releasesOfBranch, which the
            // list renders from, so this refreshes what needs refreshing and nothing else.
            //
            // Best-effort: this fetches too, so whatever broke the mutation has usually broken it
            // as well, and its failure must not swallow the report above.
            await store.dispatch('fetchReleases', { branch: branchUuid.value }).catch(() => {})
            return
        }
        // Past here the mutation SUCCEEDED. Only its own failure may be reported as an
        // auto-integrate failure: telling an operator it failed when the release exists is exactly
        // what makes them click again and create a second one. So the refresh below is best-effort
        // and the outcome is reported either way.
        const release = result.release
        if (release && release.version) {
            // A release was created and this modal is about to close, so the full
            // refresh is free: nothing the operator is still looking at gets reset.
            await onCreated().catch(() => {})
            notify('success', 'Auto Integrate Completed', `Release ${release.version} was created via auto-integration.`)
            showBranchSettingsModal.value = false
        } else {
            // Succeeded and created nothing -- usually because a matching product
            // release already exists. The modal STAYS OPEN here, so onCreated is
            // the wrong refresh: it reassigns modifiedBranch from branchData and
            // silently reverts whatever the operator had typed into the form they
            // are still sitting in, with none of the confirmation that closing the
            // modal on unsaved edits gives them (handleBranchSettingsClose).
            // Verified on the sandbox before this line existed: an edit made in the
            // settings form vanished on a null result.
            //
            // The list can still be stale -- a null result often means something
            // else created that release moments ago -- so refresh the RELEASES and
            // leave the form alone, the same split the error path above makes.
            await store.dispatch('fetchReleases', { branch: branchUuid.value }).catch(() => {})
            autoIntegratePreview.showEvaluation(result.evaluation)
            notify('info', 'Auto Integrate Completed', triggerNotice(result, result.evaluation, words.value).notice)
        }
    } finally {
        // finally, not after the notify: a failed mutation must not leave the button dead.
        autoIntegrateInFlight.value = false
    }
}

async function previewAutoIntegrate () {
    try {
        await autoIntegratePreview.preview(graphqlClient)
        if (autoIntegrateSupported.value === false) notify('info', 'Preview unavailable', 'This server does not support the auto-integrate preview.')
    } catch (e: any) {
        notify('error', 'Preview Failed', commonFunctions.extractGraphQLErrorMessage(e))
    }
}

const openBranchSettings = function() {
    originalBranch.value = commonFunctions.deepCopy(modifiedBranch.value)
    // Clear the previous open's preview before the modal shows: the trigger's success branch closes
    // the modal programmatically, which emits no update:show, so the close handler alone misses it.
    autoIntegratePreview.reset()
    showBranchSettingsModal.value = true
    if (branchData.value?.componentDetails?.type === 'PRODUCT' && isWritable.value && branchData.value?.autoIntegrate === 'ENABLED') {
        autoIntegratePreview.probeOnOpen(graphqlClient).catch((e: any) => console.warn('auto-integrate preview probe failed', e))
    }
    loadPropertyKeys()
    
    // Update URL without triggering Vue Router navigation
    const newQuery = new URLSearchParams(window.location.search)
    newQuery.set('branchSettingsView', 'true')
    const newUrl = `${window.location.pathname}?${newQuery.toString()}`
    window.history.replaceState({}, '', newUrl)
}

const normalizeDependencyPatterns = function (patterns: any[]) {
    if (!patterns) return []
    return patterns.map((pattern: any) => ({
        ...pattern,
        fallbackToBase: pattern.fallbackToBase ?? 'ENABLED'
    }))
}

const hasBranchChanges = computed(() => {
    return commonFunctions.stableStringify(originalBranch.value) !== commonFunctions.stableStringify(modifiedBranch.value)
})

const handleBranchSettingsClose = async function(show: boolean) {
    if (!show && hasBranchChanges.value) {
        const confirmed = await commonFunctions.confirmUnsavedChanges()
        if (!confirmed) {
            // Prevent closing by setting it back to true
            showBranchSettingsModal.value = true
            return
        }
        
        // Revert changes
        modifiedBranch.value = commonFunctions.deepCopy(originalBranch.value)
    }
    
    if (!show) {
        autoIntegratePreview.reset()
        // Remove branchSettingsView parameter from URL without triggering Vue Router navigation
        const newQuery = new URLSearchParams(window.location.search)
        newQuery.delete('branchSettingsView')
        const newUrl = newQuery.toString() ? `${window.location.pathname}?${newQuery.toString()}` : window.location.pathname
        window.history.replaceState({}, '', newUrl)
    }
}

const releaseFilter = ref({
    lifecycle: '',
    tagKey: '',
})

const releases: ComputedRef<any> = computed((): any => {
    return store.getters.releasesOfBranch(branchUuid.value)
})

// Initialize pagination from route query parameters
const currentPage: Ref<number> = ref(parseInt(route.query.branchReleasePage as string) || 1)
const perPage: Ref<number> = ref(parseInt(route.query.branchReleasePerPage as string) || 25)

const filteredReleases: ComputedRef<any> = computed((): any => {
    let filteredReleases = releases.value && releases.value.length ? releases.value.slice(0) : []
    if (releaseFilter.value.lifecycle) {
        filteredReleases = filteredReleases.filter((a: any) => a.lifecycle === releaseFilter.value.lifecycle)
    }
    if (releaseFilter.value.tagKey) {
        filteredReleases = filteredReleases.filter((a: any) => a.tags.find((t: any) => t.key === releaseFilter.value.tagKey))
    }
    return filteredReleases
})

const rows: ComputedRef<any> = computed((): any => {
    return filteredReleases.value.length
})

const itemsForList: ComputedRef<any> = computed((): any => {
    return filteredReleases.value.slice((currentPage.value - 1) * perPage.value, currentPage.value * perPage.value)
})

const isReleaseFilterActivated: ComputedRef<boolean>  = computed((): boolean => {
    let isActivated: boolean = false
    if (releaseFilter.value.lifecycle || releaseFilter.value.tagKey) {
        isActivated = true
    }
    return isActivated
})

const words: Ref<any> = ref({})

const branchSelectOptions = [
    {label: 'REGULAR', value: 'REGULAR'}, 
    {label: 'BASE', value: 'BASE'}, 
    {label: 'FEATURE', value: 'FEATURE'},
    {label: 'RELEASE', value: 'RELEASE'}
]
async function updateBranchDependecyStatus (uuid: string, status: string) {
    const objIndex = modifiedBranch.value.dependencies.findIndex((d: any) => d.uuid === uuid)
    modifiedBranch.value.dependencies[objIndex].status = status
    saveModifiedBranch()
}

async function setDependencyAsFollowVersion (uuid: string) {
    const objIndex = modifiedBranch.value.dependencies.findIndex((d: any) => d.uuid === uuid)
    if (modifiedBranch.value.dependencies[objIndex].isFollowVersion) {
        modifiedBranch.value.dependencies[objIndex].isFollowVersion = false
    } else {
        modifiedBranch.value.dependencies.forEach((d: any) => d.isFollowVersion = false)
        modifiedBranch.value.dependencies[objIndex].isFollowVersion = true
    }
    saveModifiedBranch()
}

async function saveModifiedBranch () {
    try {
        // Check if branch type is being changed to BASE
        if (modifiedBranch.value.type === 'BASE' && branchData.value.type !== 'BASE') {
            const result = await Swal.fire({
                titleText: `Change ${words.value.branchFirstUpper} Type to Base?`,
                text: `Changing this ${words.value.branch} to Base will automatically convert the current Base ${words.value.branch} to Regular. Only one Base ${words.value.branch} can exist per ${branchData.value.componentDetails.type === 'PRODUCT' ? 'product' : 'component'}.`,
                icon: 'warning',
                showCancelButton: true,
                confirmButtonColor: '#3085d6',
                cancelButtonColor: '#d33',
                confirmButtonText: 'Yes, change to Base',
                cancelButtonText: 'Cancel'
            })
            
            if (!result.isConfirmed) {
                return
            }
        }
        
        // If there's an active editing session, apply those changes first
        if (editingRow.value) {
            const editedRow = modifiedBranch.value.effectiveDependencies?.find(
                (dep: any) => dep.component?.uuid === editingRow.value
            )
            if (editedRow) {
                applyEditSilent(editedRow)
            }
            // Clear editing state after applying
            cancelEdit()
        }
        
        // Validate dependency patterns before saving: name patterns always, property patterns only when new or changed
        const patternError = firstPatternError(modifiedBranch.value.dependencyPatterns || [], branchData.value.dependencyPatterns || [])
        if (patternError) {
            notify('error', 'Invalid Pattern', patternError)
            return
        }
        
        // Handle custom version schema
        if (modifiedBranch.value.versionSchema === 'custom_version') {
            modifiedBranch.value.versionSchema = customBranchVersionSchema.value
        }
        
        // Remove dependencies marked for deletion before saving
        if (dependenciesMarkedForDeletion.value.size > 0) {
            modifiedBranch.value.dependencies = modifiedBranch.value.dependencies.filter(
                (d: any) => !dependenciesMarkedForDeletion.value.has(d.uuid)
            )
        }
        
        // Track if branch type was changed to BASE
        const wasChangedToBase = modifiedBranch.value.type === 'BASE' && branchData.value.type !== 'BASE'
        // The stored patterns before this save, to offer an auto-integrate run when they change
        const patternsBefore = commonFunctions.deepCopy(branchData.value.dependencyPatterns || [])
        
        const storeResp = await store.dispatch('updateBranch', modifiedBranch.value)
        modifiedBranch.value = commonFunctions.deepCopy(storeResp)
        modifiedBranch.value.dependencyPatterns = normalizeDependencyPatterns(modifiedBranch.value.dependencyPatterns)
        // Update originalBranch to match current state so hasBranchChanges() returns false
        originalBranch.value = commonFunctions.deepCopy(storeResp)
        customBranchVersionSchema.value = ''
        selectNewVcsRepo.value = false
        // Clear deletion marks and newly added marks after successful save
        dependenciesMarkedForDeletion.value.clear()
        newlyAddedDependencies.value.clear()
        notify('success', 'Success', `${words.value.branchFirstUpper} updated successfully`)
        // If branch type was changed to BASE, refresh all branches of the component
        // to update the old Base branch (now Regular) in the UI
        if (wasChangedToBase && branchData.value.component) {
            await store.dispatch('fetchBranches', { componentId: branchData.value.component, forceRefresh: true })
        }
        const patternsAfter = storeResp.dependencyPatterns || []
        if (autoIntegratePromptNeeded(patternsBefore, patternsAfter, storeResp.autoIntegrate)) {
            await promptAutoIntegrate(patternChangeKind(patternsBefore, patternsAfter))
        }
    } catch (err) {
        notify('error', 'Error Saving Branch', commonFunctions.extractGraphQLErrorMessage(err))
    }
}

// A pattern change takes effect at the next auto-integrate; the run stays an explicit click.
async function promptAutoIntegrate (kind: PatternChangeKind) {
    const answer = await Swal.fire({
        titleText: 'Trigger auto-integrate?',
        text: autoIntegratePromptText(kind),
        icon: 'question',
        showCancelButton: true,
        confirmButtonText: 'Trigger now',
        cancelButtonText: 'Later'
    })
    if (answer.isConfirmed) {
        await triggerAutoIntegrate()
    }
}

const hasBranchSettingsChanges: ComputedRef<boolean> = computed((): boolean => {
    if (!modifiedBranch.value || !branchData.value) return false
    
    // Check if there's an active editing session with unsaved changes
    const hasActiveEdit = editingRow.value !== null
    
    // Check dependency patterns changes (use stableStringify to ignore key order)
    const patternsChanged = commonFunctions.stableStringify(modifiedBranch.value.dependencyPatterns || []) !== 
        commonFunctions.stableStringify(branchData.value.dependencyPatterns || [])
    
    // Check dependencies changes (use stableStringify to ignore key order)
    const dependenciesChanged = commonFunctions.stableStringify(modifiedBranch.value.dependencies || []) !== 
        commonFunctions.stableStringify(branchData.value.dependencies || [])
    
    // Check if any dependencies are marked for deletion
    const hasDeletionMarks = dependenciesMarkedForDeletion.value.size > 0
    
    return modifiedBranch.value.name !== branchData.value.name ||
        modifiedBranch.value.versionSchema !== branchData.value.versionSchema ||
        modifiedBranch.value.marketingVersionSchema !== branchData.value.marketingVersionSchema ||
        modifiedBranch.value.metadata !== branchData.value.metadata ||
        modifiedBranch.value.type !== branchData.value.type ||
        modifiedBranch.value.vcs !== branchData.value.vcs ||
        modifiedBranch.value.vcsBranch !== branchData.value.vcsBranch ||
        modifiedBranch.value.autoIntegrate !== branchData.value.autoIntegrate ||
        modifiedBranch.value.findingAnalyticsParticipation !== branchData.value.findingAnalyticsParticipation ||
        patternsChanged ||
        dependenciesChanged ||
        hasDeletionMarks ||
        hasActiveEdit
})

function resetBranchSettings() {
    if (!branchData.value) return
    modifiedBranch.value.name = branchData.value.name
    modifiedBranch.value.versionSchema = branchData.value.versionSchema
    modifiedBranch.value.marketingVersionSchema = branchData.value.marketingVersionSchema
    modifiedBranch.value.metadata = branchData.value.metadata
    modifiedBranch.value.type = branchData.value.type
    modifiedBranch.value.vcs = branchData.value.vcs
    modifiedBranch.value.vcsBranch = branchData.value.vcsBranch
    modifiedBranch.value.autoIntegrate = branchData.value.autoIntegrate
    modifiedBranch.value.findingAnalyticsParticipation = branchData.value.findingAnalyticsParticipation || 'INCLUDED'
    modifiedBranch.value.dependencyPatterns = normalizeDependencyPatterns(
        commonFunctions.deepCopy(branchData.value.dependencyPatterns || [])
    )
    modifiedBranch.value.dependencies = commonFunctions.deepCopy(branchData.value.dependencies || [])
    modifiedBranch.value.effectiveDependencies = commonFunctions.deepCopy(branchData.value.effectiveDependencies || [])
    selectNewVcsRepo.value = false
    // Clear deletion marks and newly added marks
    dependenciesMarkedForDeletion.value.clear()
    newlyAddedDependencies.value.clear()
    // Exit edit mode after resetting
    cancelEdit()
}

const vcsRepos: Ref<any[]> = ref([])
const environmentTypes: Ref<any[]> = ref([])
const releaseTagKeys: Ref<any[]> = ref([])
const editingRow: Ref<string | null> = ref(null)
const editingStatus: Ref<string> = ref('')
const editingBranch: Ref<string> = ref('')
const editingRelease: Ref<string> = ref('')
const editingFollowVersion: Ref<boolean> = ref(false)
const editingAutoIntegrateInclusion: Ref<AutoIntegrateInclusion> = ref(AutoIntegrateInclusion.ENABLED)
const componentBranches: Ref<any[]> = ref([])
const branchReleases: Ref<any[]> = ref([])
const dependenciesMarkedForDeletion: Ref<Set<string>> = ref(new Set())
const newlyAddedDependencies: Ref<Set<string>> = ref(new Set())

const fetchVcsRepos = async function () : Promise<any[]> {
    let fetchedRepos = store.getters.vcsReposOfOrg(branchData.value.org)
    if (!fetchedRepos || !fetchedRepos.length) {
        fetchedRepos = await store.dispatch('fetchVcsRepos', branchData.value.org)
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

const fetchComponentBranches = async function (componentUuid: string) {
    try {
        // Check if branches are already in store
        let branches = store.getters.branchesOfComponent(componentUuid)
        if (!branches || !branches.length) {
            // Fetch branches from server
            await store.dispatch('fetchBranches', componentUuid)
            branches = store.getters.branchesOfComponent(componentUuid)
        }
        // Filter out archived branches and sort
        componentBranches.value = branches
            .filter((b: any) => b.status !== 'ARCHIVED')
            .sort((a: any, b: any) => {
                if (a.name === 'master' || a.name === 'main') return -1
                if (b.name === 'master' || b.name === 'main') return 1
                return a.name.localeCompare(b.name)
            })
    } catch (error) {
        console.error('Error fetching component branches:', error)
        notify('error', 'Error', 'Failed to fetch component branches')
        componentBranches.value = []
    }
}

const fetchBranchReleases = async function (branchUuid: string) {
    // Guard against null or empty branchUuid
    if (!branchUuid) {
        branchReleases.value = []
        return
    }
    
    try {
        // Check if releases are already in store
        let releases = store.getters.releasesOfBranch(branchUuid)
        if (!releases || !releases.length) {
            // Fetch releases from server - pass as object with branch property
            await store.dispatch('fetchReleases', { branch: branchUuid })
            releases = store.getters.releasesOfBranch(branchUuid)
        }
        // Sort releases by creation date (newest first)
        branchReleases.value = releases
            .filter((r: any) => r.status !== 'ARCHIVED')
            .sort((a: any, b: any) => {
                return new Date(b.createdDate).getTime() - new Date(a.createdDate).getTime()
            })
    } catch (error) {
        console.error('Error fetching branch releases:', error)
        notify('error', 'Error', 'Failed to fetch branch releases')
        branchReleases.value = []
    }
}

const addedComponent = function (component: any) {
    console.log('addedComponent called with:', component)
    
    try {
        // check if component already exists
        let exists = false
        if (component.branch) {
            const exdep = modifiedBranch.value.dependencies.filter((d: any) => (d.branch === component.branch))
            exists = exdep.length
        } else {
            const exdep = modifiedBranch.value.dependencies.filter((d: any) => (d.uuid === component.uuid))
            exists = exdep.length
        }
        if (exists) {
            notify('warning', 'Cannot Add Component', 'Component Already Exists')
            showAddComponentModal.value = false
            return
        }
        
        // Stage the new dependency instead of immediately saving; it is sent with an explicit yes
        modifiedBranch.value.dependencies.push({ ...component, autoIntegrateInclusion: AutoIntegrateInclusion.ENABLED })
        
        // Mark as newly added for visual indication
        newlyAddedDependencies.value.add(component.uuid)
        
        // Also add to effectiveDependencies for immediate display
        if (!modifiedBranch.value.effectiveDependencies) {
            modifiedBranch.value.effectiveDependencies = []
        }
        
        // Get component and branch details from store
        // The AddComponent modal dispatches fetchBranches and fetchReleases, so data should be in store
        // Access components directly from state since there's no componentByUuid getter
        let componentDetails = store.state.components.find((c: any) => c.uuid === component.uuid)
        let branchDetails = component.branch ? store.getters.branchById(component.branch) : null
        let releaseDetails = component.release ? store.state.releases.find((r: any) => r.uuid === component.release) : null
        
        console.log('Component details from store:', componentDetails)
        console.log('Branch details from store:', branchDetails)
        console.log('Release details from store:', releaseDetails)
        
        // If component not in store, we'll need to fetch it or use minimal info
        if (!componentDetails) {
            console.warn('Component not found in store, will fetch after save:', component.uuid)
            // Create minimal component object - will be properly populated after save/refresh
            componentDetails = {
                uuid: component.uuid,
                name: 'Loading...',
                type: 'COMPONENT'
            }
        }
        
        // If branch not in store, create minimal object
        if (component.branch && !branchDetails) {
            console.warn('Branch not found in store:', component.branch)
            branchDetails = {
                uuid: component.branch,
                name: 'Loading...',
                type: 'BRANCH'
            }
        }
        
        modifiedBranch.value.effectiveDependencies.push({
            component: componentDetails,
            branch: branchDetails,
            status: component.status || 'REQUIRED',
            release: component.release || null,
            releaseDetails: releaseDetails,
            isFollowVersion: component.isFollowVersion || false,
            autoIntegrateInclusion: AutoIntegrateInclusion.ENABLED,
            source: 'MANUAL'
        })
        
        console.log('Added to effectiveDependencies:', modifiedBranch.value.effectiveDependencies[modifiedBranch.value.effectiveDependencies.length - 1])
        
        notify('success', 'Dependency Added', 'Click Save Changes to persist this dependency')
    } catch (error) {
        console.error('Error in addedComponent:', error)
        notify('error', 'Error', 'Failed to add dependency: ' + String(error))
    } finally {
        // Always close modals
        showAddComponentModal.value = false
    }
}

const editableDependency = {
    editCompProj: '',
    editCompBranch: '',
    editCompStatus: '',
    editCompRelease: ''    
}

const editDependency = function (component: string, branch: string, status: string, release: string) {
    editableDependency.editCompProj = component
    editableDependency.editCompBranch = branch
    editableDependency.editCompStatus = status
    editableDependency.editCompRelease = release
    showEditComponentModal.value = true
}

const deleteDependency = function (component: string, branch: string) {
    // Mark dependency for deletion instead of immediately deleting
    if (component) {
        dependenciesMarkedForDeletion.value.add(component)
    }
}

// Dependency Pattern functions
const addDependencyPattern = function () {
    if (!modifiedBranch.value.dependencyPatterns) {
        modifiedBranch.value.dependencyPatterns = []
    }
    modifiedBranch.value.dependencyPatterns.push({
        uuid: crypto.randomUUID(),
        pattern: '',
        targetBranchName: null,
        defaultStatus: 'REQUIRED',
        fallbackToBase: 'ENABLED',
        isNew: true  // Mark as new (not saved to backend yet)
    })
}

const removeDependencyPattern = function (uuid: string) {
    // Remove pattern from UI without saving (for new patterns)
    modifiedBranch.value.dependencyPatterns = modifiedBranch.value.dependencyPatterns.filter((p: any) => p.uuid !== uuid)
}

const deleteDependencyPattern = function (uuid: string) {
    // Delete pattern and save to backend (for existing patterns)
    modifiedBranch.value.dependencyPatterns = modifiedBranch.value.dependencyPatterns.filter((p: any) => p.uuid !== uuid)
    saveModifiedBranch()
}

// Property patterns: edited in the drawer only. The key list answers only for users who may read every component of
// the organization, the same gate as adding or changing a property pattern, so its refusal hides the add action.
const showPropertyPatternDrawer: Ref<boolean> = ref(false)
const propertyPatternDrawerPattern: Ref<any> = ref(newPropertyPatternDraft())
const propertyPatternDrawerEditable: Ref<boolean> = ref(true)
const propertyKeys: Ref<any> = ref(null)
const propertyKeysAllowed: Ref<boolean> = ref(false)
let propertyKeysRequested = false

async function loadPropertyKeys () {
    if (propertyKeysRequested) return
    if (branchData.value?.componentDetails?.type !== 'PRODUCT' || !isWritable.value) return
    propertyKeysRequested = true
    try {
        const response = await graphqlClient.query({
            query: REPOSITORY_PROPERTY_KEYS_QUERY,
            variables: { orgUuid: orguuid },
            fetchPolicy: 'no-cache'
        })
        propertyKeys.value = response.data.repositoryPropertyKeys
        propertyKeysAllowed.value = !!response.data.repositoryPropertyKeys
    } catch (e: any) {
        // The expected answer for a user without org-wide read: not shown.
        propertyKeys.value = null
        propertyKeysAllowed.value = false
    }
}

const openPropertyPatternDrawer = function (row: any) {
    propertyPatternDrawerPattern.value = row ? commonFunctions.deepCopy(row) : newPropertyPatternDraft()
    propertyPatternDrawerEditable.value = propertyKeysAllowed.value
    showPropertyPatternDrawer.value = true
}

const applyPropertyPattern = function (pattern: any) {
    const list = modifiedBranch.value.dependencyPatterns || []
    const at = list.findIndex((p: any) => p.uuid === pattern.uuid)
    if (at >= 0) {
        list[at] = pattern
    } else {
        list.push(pattern)
    }
    modifiedBranch.value.dependencyPatterns = list
    showPropertyPatternDrawer.value = false
}

const confirmMatchCount = function (text: string): Promise<boolean> {
    return Swal.fire({
        titleText: 'Many components match',
        text: text,
        icon: 'warning',
        showCancelButton: true
    }).then((r: any) => r.isConfirmed)
}

const isPatternNew = function (row: any): boolean {
    // Check if pattern exists in the original branchData (saved to backend)
    if (!branchData.value.dependencyPatterns) return true
    return !branchData.value.dependencyPatterns.some((p: any) => p.uuid === row.uuid)
}

const patternTableFields: DataTableColumns<any> = [
    {
        title: 'Match by',
        key: 'matchTarget',
        width: 90,
        render: (row: any) => h(NTag, { size: 'small', type: isPropertyPattern(row) ? 'info' : 'default' },
            () => isPropertyPattern(row) ? 'Property' : 'Name')
    },
    {
        title: 'Pattern',
        key: 'pattern',
        width: 200,
        render: (row: any) => {
            if (isPropertyPattern(row)) {
                return h(NTag, { size: 'small', type: 'info', class: 'propertyPatternChip' }, () => summaryText(row))
            }
            return h(NInput, {
                value: row.pattern,
                placeholder: 'e.g., ^myapp-.*',
                onUpdateValue: (val: string) => {
                    row.pattern = val
                }
            })
        }
    },
    {
        title: () => h('span', {
            style: {
                display: 'inline-flex',
                alignItems: 'center',
                gap: '4px'
            }
        }, [
            'Target Branch',
            h(NTooltip, { trigger: 'hover' }, {
                trigger: () => h(NIcon, { size: 16, style: { cursor: 'help' } }, { default: () => h(QuestionMark) }),
                default: () => 'If not set, defaults to the BASE branch of the component. If set but the branch is not found, behaviour is controlled by the "Fallback To Base" flag.'
            })
        ]),
        key: 'targetBranchName',
        width: 200,
        render: (row: any) => {
            if (isPropertyPattern(row)) return row.targetBranchName || 'BASE branch'
            return h(NInput, {
                value: row.targetBranchName || '',
                placeholder: 'Leave empty for BASE branch',
                onUpdateValue: (val: string) => {
                    row.targetBranchName = val || null
                }
            })
        }
    },
    {
        title: () => h('span', {
            style: {
                display: 'inline-flex',
                alignItems: 'center',
                gap: '4px'
            }
        }, [
            'Status',
            h(NTooltip, { trigger: 'hover' }, {
                trigger: () => h(NIcon, { size: 16, style: { cursor: 'help' } }, { default: () => h(QuestionMark) }),
                default: () => h('div', { style: { whiteSpace: 'pre-line' } },
                    'REQUIRED: The dependency is required for the branch to be built.\nIGNORED: The dependency is ignored for the branch to be built.\nTRANSIENT: The dependency is required for the branch to be built, affects matching in the future ReARM DevOps module.\nJOB: Schedule-driven workload (k8s Job / CronJob). Included in the instance plan CDX, but excluded from product-release matching so the deployed version is allowed to lag the target until the job next runs.'
                )
            })
        ]),
        key: 'defaultStatus',
        width: 130,
        render: (row: any) => {
            if (isPropertyPattern(row)) return row.defaultStatus
            return h(NSelect, {
                value: row.defaultStatus,
                options: [
                    { label: 'REQUIRED', value: 'REQUIRED' },
                    { label: 'IGNORED', value: 'IGNORED' },
                    { label: 'TRANSIENT', value: 'TRANSIENT' },
                    { label: 'JOB', value: 'JOB' }
                ],
                onUpdateValue: (val: string) => {
                    row.defaultStatus = val
                }
            })
        }
    },
    {
        title: () => h('span', {
            style: {
                display: 'inline-flex',
                alignItems: 'center',
                gap: '4px'
            }
        }, [
            'Fallback To Base',
            h(NTooltip, { trigger: 'hover' }, {
                trigger: () => h(NIcon, { size: 16, style: { cursor: 'help' } }, { default: () => h(QuestionMark) }),
                default: () => 'If enabled, missing target branch defaults to BASE. If disabled, the dependency will not be included when the target branch is missing.'
            })
        ]),
        key: 'fallbackToBase',
        width: 150,
        render: (row: any) => {
            if (isPropertyPattern(row)) return row.fallbackToBase === 'DISABLED' ? 'DISABLED' : 'ENABLED'
            return h(NCheckbox, {
                checked: row.fallbackToBase === 'ENABLED',
                'onUpdate:checked': (value: boolean) => {
                    row.fallbackToBase = value ? 'ENABLED' : 'DISABLED'
                }
            })
        }
    },
    {
        title: 'Actions',
        key: 'actions',
        width: 100,
        render: (row: any) => {
            const isNew = isPatternNew(row)
            const buttons = [
                isPropertyPattern(row)
                    ? h(NButton, {
                        size: 'small',
                        type: 'info',
                        onClick: () => openPropertyPatternDrawer(row),
                        title: 'Edit property pattern'
                    }, { default: () => h(NIcon, null, { default: () => h(Edit) }) })
                    : h(NButton, {
                        size: 'small',
                        type: 'info',
                        onClick: () => previewPattern(row),
                        title: 'Preview pattern matches'
                    }, { default: () => h(NIcon, null, { default: () => h(Eye) }) })
            ]
            
            if (isNew) {
                // Show X button for new (unsaved) patterns - just removes from UI
                buttons.push(h(NButton, {
                    size: 'small',
                    quaternary: true,
                    onClick: () => removeDependencyPattern(row.uuid),
                    title: 'Remove pattern (not saved)'
                }, { default: () => h(NIcon, null, { default: () => h(X) }) }))
            } else {
                // Show delete button for existing (saved) patterns - deletes from backend
                buttons.push(h(NButton, {
                    size: 'small',
                    type: 'error',
                    onClick: () => deleteDependencyPattern(row.uuid),
                    title: 'Delete pattern'
                }, { default: () => h(NIcon, null, { default: () => h(Trash) }) }))
            }
            
            return h('div', { class: 'flex gap-1' }, buttons)
        }
    }
]

const previewTableFields: DataTableColumns<any> = [
    {
        title: 'Component',
        key: 'component',
        render: (row: any) => row.component?.name || 'Unknown'
    },
    {
        title: 'Branch',
        key: 'branch',
        render: (row: any) => row.branch?.name || 'Unknown'
    },
    {
        title: 'Type',
        key: 'branchType',
        render: (row: any) => h(NTag, { type: 'info', size: 'small' }, { default: () => row.branch?.type || 'Unknown' })
    },
    {
        title: 'Status',
        key: 'status',
        render: (row: any) => h(NTag, { type: 'success', size: 'small' }, { default: () => row.status || 'REQUIRED' })
    }
]

const getRowClassName = (row: any) => {
    const isMarkedForDeletion = dependenciesMarkedForDeletion.value.has(row.component?.uuid)
    const isNewlyAdded = newlyAddedDependencies.value.has(row.component?.uuid)
    
    if (isMarkedForDeletion) return 'marked-for-deletion'
    if (isNewlyAdded) return 'newly-added'
    return ''
}

function resolveComponentHref (component: any, branch?: any): string | null {
    if (!component?.uuid || !branchData.value?.org) return null
    const routeName = component.type === 'PRODUCT' ? 'ProductsOfOrg' : 'ComponentsOfOrg'
    const params: Record<string, string> = {
        orguuid: branchData.value.org,
        compuuid: component.uuid
    }
    if (branch?.uuid) params.branchuuid = branch.uuid
    return router.resolve({ name: routeName, params }).href
}

function renderDependencyComponentLink (component: any, label: string) {
    const href = resolveComponentHref(component)
    if (!href) return label
    return h('a', { href, target: '_blank', rel: 'noopener noreferrer' }, label)
}

function renderDependencyBranchLink (component: any, branch: any, label: string) {
    const href = resolveComponentHref(component, branch)
    if (!href) return label
    return h('a', { href, target: '_blank', rel: 'noopener noreferrer' }, label)
}

function autoIntegrateComponentHref (row: any): string | null {
    const known = (modifiedBranch.value?.effectiveDependencies || []).find((d: any) => d.component?.uuid === row.component?.uuid)?.component
    return resolveComponentHref({ uuid: row.component?.uuid, type: known?.type || 'COMPONENT' }, row.branch)
}

function autoIntegrateReleaseHref (uuid: string): string | null {
    return uuid ? router.resolve({ name: 'ReleaseView', params: { uuid } }).href : null
}

const effectiveDepTableFields: DataTableColumns<any> = [
    {
        title: 'Component / Product',
        key: 'component',
        render: (row: any) => {
            const isNewlyAdded = newlyAddedDependencies.value.has(row.component?.uuid)
            const name = row.component?.name || 'Unknown'
            const link = renderDependencyComponentLink(row.component, name)

            if (isNewlyAdded) {
                return h('div', { style: 'display: flex; align-items: center; gap: 8px;' }, [
                    link,
                    h(NTag, {
                        type: 'success',
                        size: 'small',
                        style: 'font-weight: bold;'
                    }, { default: () => 'NEW' })
                ])
            }

            return link
        }
    },
    {
        title: 'Branch / ' + (myorg.value?.terminology?.featureSetLabel ? myorg.value?.terminology?.featureSetLabel : 'Feature Set'),
        key: 'branch',
        render: (row: any) => {
            const isEditing = editingRow.value === row.component?.uuid
            
            if (isEditing) {
                // Show branch selection dropdown
                const branchOptions = componentBranches.value.map((b: any) => ({
                    label: b.name,
                    value: b.uuid
                }))
                
                return h(NSelectComponent, {
                    value: editingBranch.value,
                    'onUpdate:value': async (value: string) => { 
                        editingBranch.value = value
                        // Fetch releases for the newly selected branch
                        if (value) {
                            await fetchBranchReleases(value)
                        } else {
                            branchReleases.value = []
                        }
                        // Reset release selection when branch changes
                        editingRelease.value = ''
                    },
                    options: branchOptions,
                    size: 'small',
                    placeholder: 'Select branch'
                })
            }
            
            if (!row.branch) return 'Unknown'

            const isExcluded = row.status === 'IGNORED'
            const link = renderDependencyBranchLink(row.component, row.branch, row.branch.name)

            return h('span', {
                style: isExcluded ? 'opacity: 0.5' : ''
            }, [link])
        }
    },
    {
        title: 'Release',
        key: 'release',
        render: (row: any) => {
            const isEditing = editingRow.value === row.component?.uuid
            const isExcluded = row.status === 'IGNORED'
            
            if (isEditing) {
                // Show release selection dropdown with "None" option
                const releaseOptions = [
                    { label: 'None', value: '' },
                    ...branchReleases.value.map((r: any) => ({
                        label: r.version,
                        value: r.uuid
                    }))
                ]
                
                return h(NSelectComponent, {
                    value: editingRelease.value,
                    'onUpdate:value': (value: string) => { 
                        editingRelease.value = value
                    },
                    options: releaseOptions,
                    size: 'small',
                    placeholder: 'Select release',
                    clearable: true
                })
            }
            
            // Get version directly from the row data
            const version = row.releaseDetails?.version || 'Not Set'
            
            return h('span', { 
                style: isExcluded ? 'opacity: 0.5' : ''
            }, version)
        }
    },
    {
        title: 'Type',
        key: 'type',
        render: (row: any) => {
            const isExcluded = row.status === 'IGNORED'
            
            // Try to get type from row data first
            let type = row.component?.type
            
            // If not available, look up from store
            if (!type && row.component?.uuid) {
                const componentFromStore = store.state.components.find((c: any) => c.uuid === row.component.uuid)
                type = componentFromStore?.type
            }
            
            // Final fallback
            if (!type) {
                type = 'COMPONENT'
            }
            
            const color = type === 'PRODUCT' ? 'success' : 'info'
            
            return h(NTag, { 
                type: color, 
                size: 'small',
                style: isExcluded ? 'opacity: 0.5' : ''
            }, () => type)
        }
    },
    {
        title: 'Follow Version',
        key: 'isFollowVersion',
        render: (row: any) => {
            const isEditing = editingRow.value === row.component?.uuid
            const isExcluded = row.status === 'IGNORED'
            
            if (isEditing) {
                return h(NCheckbox, {
                    checked: editingFollowVersion.value,
                    'onUpdate:checked': (value: boolean) => { 
                        editingFollowVersion.value = value
                        
                        // If setting Follow Version to true, uncheck it on all other rows
                        if (value && modifiedBranch.value.effectiveDependencies) {
                            modifiedBranch.value.effectiveDependencies.forEach((d: any) => {
                                if (d.component?.uuid !== row.component?.uuid) {
                                    d.isFollowVersion = false
                                }
                            })
                            // Also clear from dependencies array
                            modifiedBranch.value.dependencies.forEach((d: any) => {
                                if (d.uuid !== row.component.uuid) {
                                    d.isFollowVersion = false
                                }
                            })
                            // Force reactivity update
                            modifiedBranch.value.effectiveDependencies = [...modifiedBranch.value.effectiveDependencies]
                        }
                    },
                    title: 'Following Dependency Version If Checked',
                    size: 'large'
                })
            }
            
            return h(NCheckbox, {
                checked: row.isFollowVersion || false,
                disabled: true,
                title: 'Following Dependency Version If Checked. Click Edit in the Actions column to Change.',
                size: 'large',
                style: isExcluded ? 'opacity: 0.5' : ''
            })
        }
    },
    {
        title: 'Status',
        key: 'status',
        render: (row: any) => {
            const isEditing = editingRow.value === row.component?.uuid
            const isExcluded = row.status === 'IGNORED'
            
            if (isEditing) {
                return h(NSelectComponent, {
                    value: editingStatus.value,
                    'onUpdate:value': (value: string) => { 
                        editingStatus.value = value
                    },
                    options: [
                        { label: 'Required', value: 'REQUIRED' },
                        { label: 'Ignored', value: 'IGNORED' },
                        { label: 'Transient', value: 'TRANSIENT' },
                        { label: 'Job', value: 'JOB' }
                    ],
                    size: 'small'
                })
            }
            
            let color = 'default'
            let label = row.status || 'UNKNOWN'
            
            switch(row.status) {
            case 'REQUIRED':
                color = 'error'
                break
            case 'TRANSIENT':
                color = 'info'
                break
            case 'IGNORED':
                color = 'default'
                break
            }
            
            return h(NTag, { 
                type: color, 
                size: 'small',
                style: isExcluded ? 'opacity: 0.5' : ''
            }, () => label)
        }
    },
    {
        title: () => h('span', {
            style: {
                display: 'inline-flex',
                alignItems: 'center',
                gap: '4px'
            }
        }, [
            INCLUSION_COLUMN_TITLE,
            h(NTooltip, { trigger: 'hover' }, {
                trigger: () => h(NIcon, { size: 16, style: { cursor: 'help' } }, { default: () => h(QuestionMark) }),
                default: () => h('div', { style: { maxWidth: '400px' } }, INCLUSION_HELP_TEXT)
            })
        ]),
        key: 'autoIntegrateInclusion',
        render: (row: any) => {
            const cell = inclusionCell(row.autoIntegrateInclusion, editingRow.value === row.component?.uuid)
            if (cell.kind === InclusionCellKind.SELECT) {
                return h(NSelectComponent, {
                    value: editingAutoIntegrateInclusion.value,
                    'onUpdate:value': (value: AutoIntegrateInclusion) => {
                        editingAutoIntegrateInclusion.value = value
                    },
                    options: INCLUSION_OPTIONS.map((o) => ({ label: o.label, value: o.value })),
                    size: 'small'
                })
            }
            if (cell.kind === InclusionCellKind.TAG) {
                return h(NTag, { type: 'warning', size: 'small', title: cell.title }, () => cell.label)
            }
            return cell.label
        }
    },
    {
        title: 'Source',
        key: 'source',
        render: (row: any) => {
            const color = row.source === 'MANUAL' ? 'info' : 'success'
            return h('div', null, [
                h(NTag, { type: color, size: 'small' }, () => row.source),
                h('div', { class: 'matchedByText', style: { fontSize: '0.85em', color: '#555' } }, matchedByText(row))
            ])
        }
    },
    {
        title: 'Actions',
        key: 'actions',
        width: 120,
        render: (row: any) => {
            // Check if this row is being edited
            const isEditing = editingRow.value === row.component?.uuid
            const isExcluded = row.status === 'IGNORED'
            
            if (isEditing) {
                return h('div', { class: 'flex gap-1 items-center' }, [
                    h(NButton, {
                        size: 'small',
                        quaternary: true,
                        onClick: () => applyEdit(row),
                        title: 'Confirm Dependency Changes and Close its editing',
                    }, { default: () => h(NIcon, { component: Check }) }),
                    h(NButton, {
                        size: 'small',
                        quaternary: true,
                        onClick: () => cancelEdit(),
                        title: 'Cancel editing',
                    }, { default: () => h(NIcon, { component: X }) })
                ])
            }
            
            const buttons = [
                // Edit button
                h(NButton, {
                    size: 'small',
                    quaternary: true,
                    onClick: () => startEdit(row),
                    title: 'Edit dependency',
                }, { default: () => h(NIcon, { component: Edit }) })
            ]
            
            // Remove/Delete button - only for manual dependencies
            if (row.source === 'MANUAL') {
                const isNewlyAdded = newlyAddedDependencies.value.has(row.component?.uuid)
                const isMarkedForDeletion = dependenciesMarkedForDeletion.value.has(row.component?.uuid)
                
                if (isNewlyAdded) {
                    // Show X icon for newly added (not yet persisted) - removes immediately
                    buttons.push(
                        h(NButton, {
                            size: 'small',
                            quaternary: true,
                            onClick: () => {
                                // Remove from dependencies
                                modifiedBranch.value.dependencies = modifiedBranch.value.dependencies.filter(
                                    (d: any) => d.uuid !== row.component?.uuid
                                )
                                // Remove from effectiveDependencies
                                modifiedBranch.value.effectiveDependencies = modifiedBranch.value.effectiveDependencies.filter(
                                    (d: any) => d.component?.uuid !== row.component?.uuid
                                )
                                // Remove from newly added set
                                newlyAddedDependencies.value.delete(row.component?.uuid)
                            },
                            title: 'Remove unsaved dependency'
                        }, { default: () => h(NIcon, { component: X }) })
                    )
                } else if (isMarkedForDeletion) {
                    // Show undo button if marked for deletion
                    buttons.push(
                        h(NButton, {
                            size: 'small',
                            quaternary: true,
                            onClick: () => dependenciesMarkedForDeletion.value.delete(row.component?.uuid),
                            title: 'Undo deletion'
                        }, { default: () => 'Undo' })
                    )
                } else {
                    // Show delete button for persisted dependencies
                    buttons.push(
                        h(NButton, {
                            size: 'small',
                            quaternary: true,
                            onClick: () => deleteDependency(row.component?.uuid, row.branch?.uuid),
                            title: 'Mark dependency for deletion. Then click on Save Changes to confirm.'
                        }, { default: () => h(NIcon, { component: Trash }) })
                    )
                }
            }
            
            return h('div', { class: 'flex gap-1 items-center' }, buttons)
        }
    }
]

const startEdit = async function(row: any) {
    // If already editing another row, apply those changes first
    if (editingRow.value && editingRow.value !== row.component?.uuid) {
        // Find the row being edited and apply changes
        const editedRow = modifiedBranch.value.effectiveDependencies?.find(
            (dep: any) => dep.component?.uuid === editingRow.value
        )
        if (editedRow) {
            applyEdit(editedRow)
        }
    }
    
    editingRow.value = row.component?.uuid
    editingStatus.value = row.status
    editingBranch.value = row.branch?.uuid || ''
    editingRelease.value = row.releaseDetails?.uuid || row.release?.uuid || ''
    editingFollowVersion.value = row.isFollowVersion || false
    editingAutoIntegrateInclusion.value = effectiveInclusion(row.autoIntegrateInclusion)
    
    // Fetch branches for this component
    if (row.component?.uuid) {
        await fetchComponentBranches(row.component.uuid)
    }
    
    // Fetch releases for the selected branch only if branch is set
    if (editingBranch.value) {
        await fetchBranchReleases(editingBranch.value)
    }
}

const cancelEdit = function() {
    editingRow.value = null
    editingStatus.value = ''
    editingBranch.value = ''
    editingRelease.value = ''
    editingFollowVersion.value = false
    editingAutoIntegrateInclusion.value = AutoIntegrateInclusion.ENABLED
    componentBranches.value = []
    branchReleases.value = []
}

const applyEditSilent = function(row: any) {
    // Apply changes without exiting edit mode
    // Check if this dependency already exists in manual dependencies
    const existingIndex = modifiedBranch.value.dependencies.findIndex(
        (d: any) => d.uuid === row.component.uuid
    )
    
    // Enforce rule: only one dependency can have isFollowVersion=true
    if (editingFollowVersion.value) {
        // Clear isFollowVersion from all other dependencies
        modifiedBranch.value.dependencies.forEach((d: any) => {
            d.isFollowVersion = false
        })
        
        // Also clear from effectiveDependencies for visual consistency
        if (modifiedBranch.value.effectiveDependencies) {
            modifiedBranch.value.effectiveDependencies.forEach((d: any) => {
                if (d.component?.uuid !== row.component.uuid) {
                    d.isFollowVersion = false
                }
            })
            // Force reactivity update
            modifiedBranch.value.effectiveDependencies = [...modifiedBranch.value.effectiveDependencies]
        }
    }
    
    const manualDep: any = manualEntryOf({
        uuid: row.component.uuid,
        branch: editingBranch.value || row.branch?.uuid,
        status: editingStatus.value,
        release: editingRelease.value || null,
        isFollowVersion: editingFollowVersion.value,
        autoIntegrateInclusion: editingAutoIntegrateInclusion.value
    })
    
    if (existingIndex >= 0) {
        // Update existing manual dependency
        modifiedBranch.value.dependencies[existingIndex] = manualDep
    } else {
        // Add as new manual dependency (will override pattern match)
        modifiedBranch.value.dependencies.push(manualDep)
    }
    
    // Also update the effectiveDependencies row so the table reflects changes immediately
    const effectiveDepIndex = modifiedBranch.value.effectiveDependencies?.findIndex(
        (d: any) => d.component?.uuid === row.component.uuid
    )
    if (effectiveDepIndex >= 0 && modifiedBranch.value.effectiveDependencies) {
        // Update the effective dependency with the new values
        modifiedBranch.value.effectiveDependencies[effectiveDepIndex].status = editingStatus.value
        modifiedBranch.value.effectiveDependencies[effectiveDepIndex].isFollowVersion = editingFollowVersion.value
        modifiedBranch.value.effectiveDependencies[effectiveDepIndex].autoIntegrateInclusion = editingAutoIntegrateInclusion.value
        
        // Update branch reference if changed
        if (editingBranch.value && editingBranch.value !== row.branch?.uuid) {
            const newBranch = componentBranches.value.find((b: any) => b.uuid === editingBranch.value)
            if (newBranch) {
                modifiedBranch.value.effectiveDependencies[effectiveDepIndex].branch = newBranch
            }
        }
        
        // Update release reference if changed
        if (editingRelease.value) {
            const newRelease = branchReleases.value.find((r: any) => r.uuid === editingRelease.value)
            if (newRelease) {
                modifiedBranch.value.effectiveDependencies[effectiveDepIndex].releaseDetails = newRelease
            }
        } else {
            modifiedBranch.value.effectiveDependencies[effectiveDepIndex].releaseDetails = null
        }
        
        // Update source to MANUAL since it's now a manual override
        modifiedBranch.value.effectiveDependencies[effectiveDepIndex].source = 'MANUAL'
    }
    
    // Don't clear editing state - stay in edit mode
}

const applyEdit = function(row: any) {
    // Apply changes and exit edit mode
    applyEditSilent(row)
    
    // Clear editing state
    editingRow.value = null
    editingStatus.value = ''
    editingBranch.value = ''
    editingRelease.value = ''
    editingFollowVersion.value = false
    editingAutoIntegrateInclusion.value = AutoIntegrateInclusion.ENABLED
    componentBranches.value = []
    branchReleases.value = []
}

const previewPattern = async function(pattern: any) {
    try {
        // Validate pattern first
        if (!pattern.pattern) {
            notify('error', 'Error', 'Pattern is required')
            return
        }
        
        // Call GraphQL to preview pattern matches
        const response = await graphqlClient.query({
            query: gql`
                query previewPattern($orgUuid: ID!, $pattern: String!, $targetBranchName: String, $defaultStatus: Status, $fallbackToBase: FallbackToBase) {
                    previewPattern(orgUuid: $orgUuid, pattern: $pattern, targetBranchName: $targetBranchName, defaultStatus: $defaultStatus, fallbackToBase: $fallbackToBase) {
                        component {
                            uuid
                            name
                        }
                        branch {
                            uuid
                            name
                            type
                        }
                        status
                    }
                }
            `,
            variables: {
                orgUuid: orguuid,
                pattern: pattern.pattern,
                targetBranchName: pattern.targetBranchName,
                defaultStatus: pattern.defaultStatus,
                fallbackToBase: pattern.fallbackToBase
            }
        })
        
        patternPreviewData.value = response.data.previewPattern
        showPatternPreviewModal.value = true
    } catch (error: any) {
        notify('error', 'Error', error.message || 'Failed to preview pattern')
    }
}

const editedComponent = function (component: any) {
    // locate component via supplied proj and branch and replace it
    let branchExists = false
    if (editableDependency.editCompBranch) {
        let exdep = modifiedBranch.value.dependencies.filter((d: any) => (d.branch === editableDependency.editCompBranch))
        branchExists = exdep.length
    }
    let replaceIndex = -1
    for (let i = 0; i < modifiedBranch.value.dependencies.length && replaceIndex < 0; i++) {
        if (branchExists && modifiedBranch.value.dependencies[i].branch === editableDependency.editCompBranch) {
            replaceIndex = i
        } else if (!branchExists && modifiedBranch.value.dependencies[i].uuid === editableDependency.editCompProj) {
            replaceIndex = i
        }
    }

    if (replaceIndex < 0) {
        notify('error', 'Error on updating requirement', 'Cannot Determine Component to Update')
    } else {
        modifiedBranch.value.dependencies[replaceIndex] = component
        saveModifiedBranch()
        showEditComponentModal.value = false
    }
}

const linkVcsRepo = function (value: any) {
    modifiedBranch.value.vcs = value.repo
    modifiedBranch.value.vcsBranch = value.branch
    isLinkVcsRepo.value = false
    saveModifiedBranch()
}

const resetReleaseFilter = function () {
    releaseFilter.value = {
        lifecycle: '',
        tagKey: '',
    }
}

const handleComparison = function (rowKeys: any[]) {
    // check if release to compare already has this release
    if (rowKeys.length > 2) rowKeys = []
    releasesToCompare.value = rowKeys
    if (releasesToCompare.value.length > 1) {
        showReleaseComparisonModal.value = true
    }
    if (rowKeys.length > 1) releasesToCompare.value = []
}

const resetComparison = function () {
    releasesToCompare.value = []
    // uncheck checkboxes
    Object.keys(comparisonCheckboxes.value).forEach(checkbox => {
        comparisonCheckboxes.value[checkbox] = false
    })
}
const getNextVersion = async function (branch: string){
    let resp = await graphqlClient.query({
        query: gql`
            query getNextVersion($branchUuid: ID!) {
                getNextVersion(branchUuid: $branchUuid)
            }
            `,
        variables: { branchUuid: branch },
        fetchPolicy: 'no-cache'
    })
    currentNextVersion.value = resp.data.getNextVersion
}
const nextVersion: Ref<any> = ref("")
const currentNextVersion: Ref<any> = ref("")
async function onCreated () {
    if (!branchData.value || !branchData.value.uuid) {
        if(branchUuid.value!=''){
            modifiedBranch.value = commonFunctions.deepCopy((await store.dispatch('fetchBranch', branchUuid.value)))
        }
    } else {
        modifiedBranch.value = commonFunctions.deepCopy(branchData.value)
    }
    modifiedBranch.value.dependencyPatterns = normalizeDependencyPatterns(modifiedBranch.value.dependencyPatterns)
    if (false && myUser.installationType !== 'OSS')  environmentTypes.value = await loadEnvironmentTypes (branchData.value.org)
    const rlz = await store.dispatch('fetchReleases', {branch: branchUuid.value})
    // compute list of tag keys
    const tagKeyMap: any = {}
    rlz.forEach((r: any) => {
        if (r.tags && r.tags.length) {
            const tagKeyArr = r.tags.map((t: any) => t.key)
            if (tagKeyArr && tagKeyArr.length) {
                tagKeyArr.forEach((tk: string) => {tagKeyMap[tk] = true})
            }
        }
    })
    releaseTagKeys.value = Object.keys(tagKeyMap)
        .map((x: string) => {return {label: x, value: x}})
    fetchVcsRepos()
    words.value = commonFunctions.resolveWords(branchData.value.componentDetails.type === 'COMPONENT', myorg.value?.terminology)
    loadPropertyKeys()
}


const setNextVersion = async function(){
    try{
        await graphqlClient.mutate({
            mutation: gql`
                mutation setNextVersion($branchUuid: ID!, $versionString: String!) {
                    setNextVersion(branchUuid: $branchUuid, versionString: $versionString)
                }`,
            variables: {
                branchUuid: branchUuid.value,
                versionString: nextVersion.value
            }
        })
    }   catch (err: any) {
        Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(err.message), icon: 'error' })
    }
    
    showSetNextVersionModal.value = false
    await getNextVersion(branchUuid.value)
    nextVersion.value = ''

}

const openNextVersionModal = async function(){
    await getNextVersion(branchUuid.value)
    showSetNextVersionModal.value = true
}

const releaseFields: ComputedRef<any[]>  = computed((): any[] => {

    const fields: any[] = []

    if(compareMode.value){
        fields.push({type: 'selection'})
    }
    fields.push(
        {
            key: 'version',
            title: (column: any) => {
                let els = []
                els.push('Version')
                if (branchData.value.componentDetails.type === 'PRODUCT') {
                    els.push(
                        h(
                            NIcon,
                            {
                                title: 'Compare Release Components',
                                class: 'icons clickable',
                                size: 25,
                                onClick: () => compareMode.value = !compareMode.value
                            },
                            () => h(LayoutColumns)
                        )
                    )
                }
                const lifecycleEl = h('div', [
                    'Lifecycle:',
                    h(NSelect, {
                        options: [{value: '', label: ''}].concat(constants.LifecycleOptions.map((x: any) => ({ value: x.key, label: x.label }))),
                        defaultValue: releaseFilter.value.lifecycle,
                        'on-update:value': (value: string) => releaseFilter.value.lifecycle = value
                    })
                ])
                const tagEl = h('div', [
                    'Tag key:',
                    h(NSelect, {
                        options: [{value: '', label: ''}].concat(releaseTagKeys.value),
                        defaultValue: releaseFilter.value.tagKey,
                        'on-update:value': (value: string) => releaseFilter.value.tagKey = value
                    })
                ])
                els.push(h(
                    NPopover, {
                        trigger: 'hover',
                        style: 'width: 300px;'
                    }, {
                        trigger: () => h(
                            NIcon,
                            {
                                title: 'Filter',
                                class: 'icons clickable',
                                size: 25,
                                color: isReleaseFilterActivated.value ? 'red' : ''
                            },
                            () => h(Filter)
                        ),
                        default: () =>  [
                            lifecycleEl,
                            tagEl,
                            h(NButton, {
                                type: 'warning',
                                onClick: () => resetReleaseFilter()
                            },
                            () => 'Reset'),
                        ]
                    }

                ))
                return h('div', els)
            },
            render: (row: any) => {
                let els: any[] = []
                els.push(
                    h('a', {
                        onClick: (e: Event) => {
                            e.preventDefault()
                            showRelease(row.uuid)
                        },
                        href: '#'
                    }, [h('span', row.version)]
                    )
                )
                if(isWritable.value && branchData.value.componentDetails.type === 'PRODUCT'){
                    els.push(
                        h(
                            NIcon,
                            {
                                title: 'Create ' + words.value.branchFirstUpper + ' From Release',
                                class: 'icons clickable',
                                size: 25,
                                onClick: () => cloneReleaseToFs(row.uuid, row.version)
                            },
                            () => h(Copy)
                        )
                    )
                }
                return h('div', els)
            }
        }
    )
    if (marketingVersionEnabled.value) fields.push(
        {
            key: 'marketingVersion',
            title: 'Marketing Version'
        }
    )
    fields.push(
        {
            key: 'createdDate',
            title: 'Created',
            render: (row: any) => (new Date(row.createdDate)).toLocaleString('en-CA', {hour12: false})
        },
        {
            key: 'lifecycle',
            title: 'Lifecycle',
            render: (row: any) => (constants.LifecycleOptions.find(lo => lo.key === row.lifecycle)?.label)
        }
    )
    fields.push({
        key: 'vulnerabilities',
        title: 'Vulnerabilities',
        render: (row: any) => renderVulnerabilityCells(row, getReleaseScanStatus(row, dtrackConfigured.value), viewDetailedVulnerabilitiesForRelease)
    })
    fields.push({
        key: 'violations',
        title: 'Violations',
        render: (row: any) => renderViolationCells(row, getReleaseScanStatus(row, dtrackConfigured.value), viewDetailedVulnerabilitiesForRelease)
    })

    return fields
})

// Detailed vulnerability modal state and logic (mirrors ReleaseView)
const showDetailedVulnerabilitiesModal = ref(false)
const detailedVulnerabilitiesData: Ref<any[]> = ref([])
const loadingVulnerabilities: Ref<boolean> = ref(false)
const selectedReleaseForModal: Ref<any> = ref(null)

// Per-modal context for Dependency-Track linking
const currentReleaseArtifacts: Ref<any[]> = ref([])
const currentReleaseOrgUuid: Ref<string> = ref('')
const currentDtrackProjectUuids: Ref<string[]> = ref([])
const currentSeverityFilter: Ref<string> = ref('')
const currentTypeFilter: Ref<string | string[]> = ref('')

async function viewDetailedVulnerabilitiesForRelease(releaseRow: any, severityFilter: string = '', typeFilter: string | string[] = '') {
    loadingVulnerabilities.value = true
    showDetailedVulnerabilitiesModal.value = true
    selectedReleaseForModal.value = releaseRow
    currentSeverityFilter.value = severityFilter
    currentTypeFilter.value = typeFilter
    try {
        const releaseData = await ReleaseVulnerabilityService.fetchReleaseVulnerabilityData(
            releaseRow.uuid,
            branchData.value.org
        )
        
        // Update reactive values with the processed data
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

async function handleRefreshVulnerabilityData() {
    if (selectedReleaseForModal.value) {
        loadingVulnerabilities.value = true
        // Add a 5 second delay to allow backend to process changes
        setTimeout(async () => {
            await viewDetailedVulnerabilitiesForRelease(selectedReleaseForModal.value)
        }, 3000)
    }
}

const releaseRowkey = (row: any) => row.uuid

// True while the URL watcher below writes the pagination refs: their
// watchers must not push for URL-originated writes — restoring a
// perPage entry would otherwise push a page-1 query and destroy the
// forward history stack.
let applyingPaginationFromUrl = false

// Watch pagination changes and sync to route query parameters
watch(currentPage, (newPage) => {
    if (applyingPaginationFromUrl) return
    router.push({
        query: { ...route.query, branchReleasePage: newPage.toString() }
    })
})

watch(perPage, (newPerPage) => {
    if (applyingPaginationFromUrl) return
    router.push({
        query: { ...route.query, branchReleasePerPage: newPerPage.toString(), branchReleasePage: '1' }
    })
    currentPage.value = 1
})

// Query-only navigations no longer remount the view (router-view keys on
// path), so browser back/forward re-applies URL pagination here; absent
// params = the defaults, mirroring the old remount-initializer.
watch(() => [route.query.branchReleasePage, route.query.branchReleasePerPage], async () => {
    applyingPaginationFromUrl = true
    try {
        const page = parseInt(route.query.branchReleasePage as string) || 1
        const size = parseInt(route.query.branchReleasePerPage as string) || 25
        if (page !== currentPage.value) currentPage.value = page
        if (size !== perPage.value) perPage.value = size
        // Hold the flag through the watcher flush so the sync watchers
        // above observe it.
        await nextTick()
    } finally {
        applyingPaginationFromUrl = false
    }
})

onCreated().then(() => {
    // Initialize branch settings modal from URL query parameter after data is loaded
    if (route.query.branchSettingsView === 'true') {
        openBranchSettings()
    }
})

</script>

<!-- Add "scoped" attribute to limit CSS to this component only -->
<style scoped lang="scss">
.branchSettingsActions {
    padding: 15px;
    background-color: #f5f5f5;
    border-radius: 8px;
}

:deep(.marked-for-deletion) {
    text-decoration: line-through;
    opacity: 0.5;
    color: #d03050 !important;
}

:deep(.newly-added) {
    background-color: #e8f5e9 !important;
    font-style: italic;
    border-left: 4px solid #4caf50 !important;
    box-shadow: inset 0 0 0 1px #c8e6c9 !important;
}
.versionSchemaBlock, .versionMetadataBlock, .branchNameBlock, .branchTypeBlock, .linkedVcsRepoBlock, .findingAnalyticsParticipationBlock, .vcsBranchBlock, .autoIntegrateBlock {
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
.linkedVcsRepoBlock {
    margin-bottom: 10px;
}
.releaseList {
    display: grid;
    grid-template-columns: 1fr 200px 100px;
    border-radius: 6px;
    div {
        border-style: solid;
        border-width: thin;
        border-color: #edf2f3;
        padding-left: 2px;
    }
    .releaseDetails {
        grid-column: 1/5;
        overflow-wrap: break-word;
        .releaseDetailContent div {
           border: none;
        }
        .editReleaseIcon {
            float: right;
        }
        .releaseDetailsInnerHeader {
            margin-top: 7px;
            font-weight: bold;
        }
    }
}
.releaseList:hover {
    background-color: #d9eef3;
}
.releaseHeader {
    background-color: #f9dddd;
    font-weight: bold;
}
.branchControls {
    display: grid;
    grid-template-columns: 1fr 30px;
}
.componentRequirements {
    display: grid;
    grid-template-columns: 500px 120px 70px;
}

.componentRequirements:hover {
    background-color: #d9eef3;
}
:deep(.n-data-table-th--selection) {
    .n-checkbox-box-wrapper{
        visibility: hidden;
    }
}
.charts {
    display: grid;
}
</style>