<template>
    <div>
        <h4>Organization Settings</h4>
        <!-- Line tabs with scroll buttons: the strip scrolls instead of clipping on narrow windows (FDAW-409). -->
        <n-tabs ref="orgTabsRef" type="line" show-scroll-button :value="currentTab" @update:value="handleTabSwitch" size="medium" animated style="margin-bottom: 16px;" v-tabs-a11y>
            <n-tab-pane name="integrations" tab="Integrations" v-if="isOrgAdmin">
                <OrgIntegrations
                    :orguuid="orgResolved"
                    :is-writable="isWritable"
                    :is-org-admin="isOrgAdmin"
                    :is-global-admin="isGlobalAdmin"
                    :installation-type="myUser.installationType"
                />
            </n-tab-pane>

            <n-tab-pane name="policies" tab="Policies" v-if="myUser.installationType !== 'OSS'">
                <div class="programmaticAccessBlock mt-4">
                    <n-space v-if="showPopulateApprovalDefaultsButton" style="margin-bottom: 16px;">
                        <n-button type="primary" @click="showPopulateApprovalDefaultsModal = true">
                            Populate Default Approval Setup
                        </n-button>
                    </n-space>
                    <n-tabs ref="policyTabsRef" type="line" show-scroll-button :value="policySubTab" @update:value="handlePolicySubTabSwitch" size="medium" animated style="margin-bottom: 16px;" v-tabs-a11y>
                    <n-tab-pane name="approvalPoliciesInner" tab="Approval Policies">
                    <h4>Approval Policies:
                        <Icon v-if="isWritable" class="clickable addIcon" size="25" title="Create Approval Policy" @click="showCreateApprovalPolicy = true">
                            <CirclePlus/>
                        </Icon>
                    </h4>
                    <n-data-table :data="approvalPolicyTableData" :columns="approvalPolicyFields" :row-key="dataTableRowKey" :pagination="globalEventsPagination" :row-props="approvalPolicyRowProps" :row-class-name="approvalPolicyRowClassName" />

                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        style="width: 90%;" 
                        v-model:show="showCreateApprovalPolicy" 
                        title="Create Approval Policy"
                    >
                        <create-approval-policy
                            :orgProp="orgResolved" 
                            :isHideTitle="true"
                            @approvalPolicyCreated="approvalPolicyCreated"/>
                    </n-modal>

                    <div v-if="!selectedPolicyUuid" class="text-muted" style="margin-top: 12px;">
                        Click an approval policy row above to manage its rules and actions.
                    </div>
                    <template v-if="selectedPolicyUuid">
                    <h4>Policy-Wide Actions:
                        <Icon v-if="isWritable" class="clickable addIcon" size="25" title="Add Policy-Wide Action" @click="resetGlobalOutputEvent(); loadEnvironmentTypesForOutputEvents(); showCreateGlobalOutputEventModal = true">
                            <CirclePlus/>
                        </Icon>
                    </h4>
                    <div>
                        <n-data-table :data="globalOutputEvents" :columns="globalOutputEventTableFields" :row-key="dataTableRowKey" :pagination="globalEventsPagination" />
                        <n-modal
                            v-model:show="showCreateGlobalOutputEventModal"
                            preset="dialog"
                            :show-icon="false"
                            style="width: 90%"
                        >
                            <n-form :model="globalOutputEvent">
                                <h2>{{ globalOutputEvent.uuid ? 'Edit' : 'Add' }} Policy-Wide Action</h2>
                                <n-space vertical size="large">
                                    <n-form-item label="Name" path="name">
                                        <n-input v-model:value="globalOutputEvent.name" required placeholder="Enter name" />
                                    </n-form-item>
                                    <n-form-item label="Type" path="type">
                                        <n-select v-model:value="globalOutputEvent.type" required :options="outputTriggerTypeOptionsForSelect" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'TEA_PUBLISH' || globalOutputEvent.type === 'TEA_HIDE'" label="Settings">
                                        <span class="text-muted">None: the effective TEA profile at firing time decides what is published or hidden.</span>
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'RELEASE_LIFECYCLE_CHANGE'" label="Lifecycle To Change To" path="toReleaseLifecycle">
                                        <n-select v-model:value="globalOutputEvent.toReleaseLifecycle" required :options="outputTriggerLifecycleOptions" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER'" label="Choose CI Integration" path="integration">
                                        <n-select v-model:value="globalOutputEvent.integration" placeholder="Select Integration" :options="ciIntegrationsForGlobalSelect" />
                                    </n-form-item>
                                    <n-alert v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && (selectedGlobalCiIntegration.type === 'GITHUB' || selectedGlobalCiIntegration.type === 'GITLAB')" type="info" :show-icon="false" style="font-size: 12px; margin-bottom: 8px;">
                                        Policy-wide actions use the <strong>component's VCS</strong> at fire time. If a participating component has no VCS configured, this action is silently skipped for that component.
                                    </n-alert>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'GITHUB'" label="Installation ID" path="schedule">
                                        <n-input v-model:value="globalOutputEvent.schedule" required placeholder="Enter GitHub Installation ID" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'GITHUB'" label="Name of GitHub Actions Event" path="eventType">
                                        <n-input v-model:value="globalOutputEvent.eventType" placeholder="Enter Name of GitHub Actions Event" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'GITHUB'" label="Optional Client Payload JSON" path="clientPayload">
                                        <n-input v-model:value="globalOutputEvent.clientPayload" placeholder="Enter Additional Optional Client Payload JSON" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'GITLAB'" label="GitLab Schedule Id" path="schedule">
                                        <n-input type="number" v-model:value="globalOutputEvent.schedule" required placeholder="Enter numeric GitLab Schedule Id" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'JENKINS'" label="Jenkins Job Name" path="schedule">
                                        <n-input v-model:value="globalOutputEvent.schedule" required placeholder="Jenkins Job Name" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'ADO'" label="Azure DevOps Project Name" path="eventType">
                                        <n-input v-model:value="globalOutputEvent.eventType" required placeholder="Enter Azure DevOps project name" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'ADO'" label="Pipeline Definition ID" path="schedule">
                                        <n-input v-model:value="globalOutputEvent.schedule" required placeholder="Enter Pipeline Definition ID" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER' && selectedGlobalCiIntegration && selectedGlobalCiIntegration.type === 'ADO'" label="Optional Parameters" path="clientPayload">
                                        <n-input v-model:value="globalOutputEvent.clientPayload" placeholder="Enter Optional Parameters (JSON)" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" label="Choose Validation Integration" path="integration">
                                        <n-select v-model:value="globalOutputEvent.integration" placeholder="Select GitHub Validate Integration" :options="validationIntegrationsForGlobalSelect" />
                                    </n-form-item>
                                    <n-alert v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" type="info" :show-icon="false" style="font-size: 12px; margin-bottom: 8px;">
                                        Policy-wide actions use the <strong>component's VCS</strong> at fire time. If a participating component has no VCS configured, this action is silently skipped for that component.
                                    </n-alert>
                                    <n-form-item v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" label="Installation ID" path="schedule">
                                        <n-input v-model:value="globalOutputEvent.schedule" required placeholder="Enter GitHub Installation ID" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" label="Conclusion" path="eventType">
                                        <n-select v-model:value="globalOutputEvent.eventType" required :options="externalValidationConclusionOptions" placeholder="Select check-run conclusion" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" path="clientPayload">
                                        <template #label>
                                            <span style="display: inline-flex; align-items: center; gap: 6px;">
                                                Optional Output JSON (title / summary / text)
                                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                                    <template #trigger>
                                                        <n-icon size="16" class="clickable"><Info20Regular /></n-icon>
                                                    </template>
                                                    Static JSON. When set, ReARM sends this as the GitHub check-run "output" verbatim — title, summary and text fields all replace ReARM's defaults (including the auto metrics summary). Leave empty to keep defaults. Use the Dynamic CEL field below if you need per-release values.
                                                </n-tooltip>
                                                <n-button text type="primary" size="tiny" @click="populateGlobalOutputClientPayloadDefault">
                                                    <template #icon><n-icon><Clipboard /></n-icon></template>
                                                    Use template
                                                </n-button>
                                            </span>
                                        </template>
                                        <n-input v-model:value="globalOutputEvent.clientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" placeholder='{"title":"...","summary":"...","text":"..."}' />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" path="celClientPayload">
                                        <template #label>
                                            <span style="display: inline-flex; align-items: center; gap: 6px;">
                                                Dynamic output (CEL string expression)
                                                <n-tooltip trigger="hover" style="max-width: 360px;">
                                                    <template #trigger>
                                                        <n-icon size="16" class="clickable"><Info20Regular /></n-icon>
                                                    </template>
                                                    CEL expression evaluated at fire time against the release. Result must be a JSON string with title / summary / text — it overwrites the Optional Output JSON above for this dispatch. Available bindings: release.version, release.lifecycle, release.criticalVulns, release.highVulns, release.mediumVulns, release.lowVulns, release.securityViolations, release.licenseViolations, release.operationalViolations.
                                                </n-tooltip>
                                                <n-button text type="primary" size="tiny" @click="populateGlobalOutputCelClientPayloadDefault">
                                                    <template #icon><n-icon><Clipboard /></n-icon></template>
                                                    Use template
                                                </n-button>
                                            </span>
                                        </template>
                                        <n-input v-model:value="globalOutputEvent.celClientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" style="font-family: monospace;" placeholder='"{\"title\":\"ReARM verdict: \" + ...}"' />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EXTERNAL_VALIDATION'" label="Override Check Name (optional)" path="checkName">
                                        <n-input v-model:value="globalOutputEvent.checkName" placeholder="Defaults to rearm/<componentName>; override e.g. rearm/policy" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'PR_COMMENT'" label="Choose Validation Integration" path="integration">
                                        <n-select v-model:value="globalOutputEvent.integration" placeholder="Select GitHub Validate Integration" :options="validationIntegrationsForGlobalSelect" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'PR_COMMENT'" label="Installation ID" path="schedule">
                                        <n-input v-model:value="globalOutputEvent.schedule" required placeholder="Enter GitHub Installation ID" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'PR_COMMENT'" label="Optional Comment Suffix (markdown)" path="clientPayload">
                                        <n-input v-model:value="globalOutputEvent.clientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" placeholder="### See also&#10;- [Runbook](https://...)" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'PR_COMMENT'" label="Dynamic Comment Suffix (CEL string expression)" path="celClientPayload">
                                        <n-input v-model:value="globalOutputEvent.celClientPayload" type="textarea" :autosize="{ minRows: 2, maxRows: 8 }" style="font-family: monospace;" placeholder='"_Triggered for release " + release.version + "._"' />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'INTEGRATION_TRIGGER'" label="Dynamic client payload (CEL string expression)" path="celClientPayload">
                                        <n-input v-model:value="globalOutputEvent.celClientPayload" style="font-family: monospace;" placeholder='"refs/tags/" + release.version' />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EMAIL_NOTIFICATION'" label="Email Message Contents" path="notificationMessage">
                                        <n-input v-model:value="globalOutputEvent.notificationMessage" placeholder="Email Message Contents" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'EMAIL_NOTIFICATION'" label="Dynamic message (CEL string expression)" path="celClientPayload">
                                        <n-input v-model:value="globalOutputEvent.celClientPayload" style="font-family: monospace;" placeholder='"Release " + release.version + " reached " + release.lifecycle' />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'VDR_SNAPSHOT_ARTIFACT'" label="Include Suppressed Vulnerabilities" path="includeSuppressed">
                                        <n-switch v-model:value="globalOutputEvent.includeSuppressed" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'VDR_SNAPSHOT_ARTIFACT'" label="Snapshot tagging">
                                        <n-radio-group v-model:value="globalSnapshotMode">
                                            <n-radio value="NONE">None (date-stamped)</n-radio>
                                            <n-radio value="APPROVAL">Tag by approval entry</n-radio>
                                            <n-radio value="LIFECYCLE">Tag by lifecycle</n-radio>
                                        </n-radio-group>
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'VDR_SNAPSHOT_ARTIFACT' && globalSnapshotMode === 'APPROVAL'" label="Snapshot approval entry">
                                        <n-select v-model:value="globalOutputEvent.snapshotApprovalEntry" :options="globalApprovalEntryOptionsForTriggers" placeholder="Select approval entry" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'VDR_SNAPSHOT_ARTIFACT' && globalSnapshotMode === 'LIFECYCLE'" label="Snapshot lifecycle">
                                        <n-select v-model:value="globalOutputEvent.snapshotLifecycle" :options="outputTriggerLifecycleOptions" placeholder="Select lifecycle" />
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'ADD_APPROVED_ENVIRONMENT'" label="Approved Environment" path="approvedEnvironment">
                                        <n-select v-model:value="globalOutputEvent.approvedEnvironment" filterable :options="environmentOptions" placeholder="Select an environment (e.g. UAT)" />
                                    </n-form-item>
                                    <!-- LOCK. Unlike every other action, this one outlives the release that
                                         fired it, which is why it asks who may clear it and on what terms. -->
                                    <n-form-item v-if="globalOutputEvent.type === 'LOCK'" label="What to lock" path="lockScope">
                                        <n-radio-group v-model:value="globalOutputEvent.lockScope">
                                            <n-radio value="BRANCH">The branch the release is on</n-radio>
                                            <n-radio value="COMPONENT">The whole component</n-radio>
                                        </n-radio-group>
                                        <template #feedback>
                                            A lock refuses version assignment, release creation and release content
                                            on what it covers, until somebody releases it. Reading, and moving
                                            releases that already exist, are untouched.
                                        </template>
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'LOCK'" label="Who may release it" path="lockUnlockLevel">
                                        <n-radio-group v-model:value="globalOutputEvent.lockUnlockLevel">
                                            <n-radio value="AGENT">Any recognized principal, including an agent through the API</n-radio>
                                            <n-radio value="HUMAN">Any user, but not an agent</n-radio>
                                            <n-radio value="ADMIN">An administrator</n-radio>
                                        </n-radio-group>
                                        <template #feedback>
                                            A disowned or contested commit raises this to administrator on its own,
                                            whatever is chosen here.
                                        </template>
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'LOCK'" label="What must be true first" path="lockAttestationRequirement">
                                        <n-radio-group v-model:value="globalOutputEvent.lockAttestationRequirement">
                                            <n-radio value="NONE">Nothing — whoever holds the level above just releases it</n-radio>
                                            <n-radio value="ANY">Every cause claimed by anyone</n-radio>
                                            <n-radio value="HUMAN">Every cause claimed by a person</n-radio>
                                        </n-radio-group>
                                        <template #feedback>
                                            The causes are the release that failed this rule and every commit in it
                                            nobody is accountable for. With "claimed by anyone" the lock releases
                                            itself the moment the last one is claimed — the shape that lets an agent
                                            fix its own mistake and carry on.
                                        </template>
                                    </n-form-item>
                                    <n-form-item v-if="globalOutputEvent.type === 'LOCK'" label="Reason" path="lockReason">
                                        <n-input v-model:value="globalOutputEvent.lockReason"
                                            placeholder="e.g. a commit in this build is not recognized" />
                                        <template #feedback>
                                            Shown verbatim in every refusal, so write it for whoever hits it.
                                            Defaults to this action's name.
                                        </template>
                                    </n-form-item>
                                    <n-button @click="addGlobalOutputEvent" type="success">Save</n-button>
                                </n-space>
                            </n-form>
                        </n-modal>
                    </div>

                    <h4>Policy-Wide Rules:
                        <Icon v-if="isWritable" class="clickable addIcon" size="25" title="Add Policy-Wide Rule" @click="resetGlobalInputEvent(); showCreateGlobalInputEventModal = true">
                            <CirclePlus/>
                        </Icon>
                    </h4>
                    <div>
                        <n-data-table :data="globalInputEvents" :columns="globalInputEventTableFields" :row-key="dataTableRowKey" :pagination="globalEventsPagination" />
                        <n-modal
                            v-model:show="showCreateGlobalInputEventModal"
                            preset="dialog"
                            :show-icon="false"
                            style="width: 90%"
                        >
                            <n-form :model="globalInputEvent">
                                <h2>{{ globalInputEvent.uuid ? 'Edit' : 'Add' }} Policy-Wide Rule</h2>
                                <n-space vertical size="large">
                                    <n-form-item path="enabled">
                                        <template #label><strong>Enabled</strong></template>
                                        <n-switch v-model:value="globalInputEvent.enabled" />
                                        <n-text depth="3" style="font-size: 12px; margin-left: 10px;">
                                            Disabled rules never fire for any component using this policy, regardless of per-component opt-out.
                                        </n-text>
                                    </n-form-item>
                                    <n-form-item path="name">
                                        <template #label><strong>Name</strong></template>
                                        <n-input v-model:value="globalInputEvent.name" required placeholder="Enter name" />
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
                                            v-model="globalInputEvent.preconditionCelExpression"
                                            @update:issues="(v: string[]) => { globalRulePreconditionIssues = v }"
                                            :approval-entry-options="globalApprovalEntryOptionsForTriggers"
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
                                            v-model="globalInputEvent.celExpression"
                                            @update:issues="(v: string[]) => { globalRuleConditionIssues = v }"
                                            :approval-entry-options="globalApprovalEntryOptionsForTriggers"
                                            :error="globalCelExpressionError"
                                            :precondition-cel-expression="globalInputEvent.preconditionCelExpression"
                                            @set-precondition="(v: string) => { globalInputEvent.preconditionCelExpression = v }"
                                        />
                                    </n-form-item>
                                    <n-form-item path="globalInputEvent.outputEvents">
                                        <template #label><strong>Actions when condition is met</strong></template>
                                        <n-space vertical size="small" style="width: 100%;">
                                            <n-select v-model:value="globalInputEvent.outputEvents"
                                            :options="globalOutputEventsForInputForm" multiple
                                            placeholder="Fired when the condition above is TRUE" />
                                            <!-- Inline action create — saves the action immediately and
                                                 attaches its uuid back to the rule's true-branch list. -->
                                            <n-button v-if="isWritable" size="tiny" dashed @click="openCreateActionFromRule('true')">
                                                + Create new action
                                            </n-button>
                                        </n-space>
                                    </n-form-item>
                                    <n-form-item path="globalInputEvent.outputEventsOnFalse">
                                        <template #label><strong>Actions when condition is NOT met (optional)</strong></template>
                                        <n-space vertical size="small" style="width: 100%;">
                                            <n-select v-model:value="globalInputEvent.outputEventsOnFalse"
                                            :options="globalOutputEventsForInputForm" multiple
                                            placeholder="Optional — fired when the condition above is FALSE. Lets you express 'else B' in one rule." />
                                            <n-button v-if="isWritable" size="tiny" dashed @click="openCreateActionFromRule('false')">
                                                + Create new action
                                            </n-button>
                                        </n-space>
                                    </n-form-item>
                                    <n-space align="center" size="small">
                                        <n-button @click="addGlobalInputEvent" type="success"
                                            :disabled="globalRuleConditionIssues.length > 0 || globalRulePreconditionIssues.length > 0"
                                            data-testid="global-rule-save">Save</n-button>
                                        <span v-if="globalRuleConditionIssues.length > 0 || globalRulePreconditionIssues.length > 0" style="font-size: 12px; color: #d03050;">
                                            Complete the condition before saving.
                                        </span>
                                    </n-space>
                                </n-space>
                            </n-form>
                        </n-modal>
                    </div>
                    </template>
                    </n-tab-pane>

                    <n-tab-pane name="agentPolicies" tab="AI Agent Policies">
                        <AiAgentPoliciesOfOrg :embedded="true"/>
                    </n-tab-pane>
                    <n-tab-pane name="approvalRoles" tab="Approval Roles">
                    <h4>Approval Roles:
                        <Icon v-if="isWritable" class="clickable addIcon" size="25" title="Create Approval Role" @click="showCreateApprovalRole = true">
                            <CirclePlus/>
                        </Icon>
                    </h4>
                    <n-data-table :columns="approvalRoleFields" :data="myorg.approvalRoles" class="table-hover" :pagination="globalEventsPagination"></n-data-table>
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        style="width: 90%;" 
                        v-model:show="showCreateApprovalRole" 
                        title="Create Approval Role"
                    >
                        <n-form :model="newApprovalRole">
                            <n-form-item path="id" label="Role ID">
                                <n-input v-model:value="newApprovalRole.id" placeholder="Enter New Approval Role ID"
                                required />
                            </n-form-item>
                            <n-form-item path="displayView" label="Role Display Name">
                                <n-input v-model:value="newApprovalRole.displayView" required placeholder="Enter New Approval Role Display Name" />
                            </n-form-item>
                            <n-space>
                                <n-button type="success" @click="addApprovalRole">Create</n-button>
                                <n-button type="warning" @click="resetCreateApprovalRole">Reset</n-button>
                            </n-space>
                        </n-form>
                    </n-modal>

                    </n-tab-pane>

                    <n-tab-pane name="approvalEntries" tab="Approval Entries">
                    <h4>Approval Entries:
                        <Icon v-if="isWritable" class="clickable addIcon" size="25" title="Create Approval Entry" @click="showCreateApprovalEntry = true">
                            <CirclePlus/>
                        </Icon>
                    </h4>
                    <n-data-table :data="approvalEntryTableData" :columns="approvalEntryFields" :row-key="dataTableRowKey" :pagination="globalEventsPagination" />
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        style="width: 90%;" 
                        v-model:show="showCreateApprovalEntry" 
                        title="Create Approval Entry"
                    >
                        <create-approval-entry 
                            :orgProp="orgResolved"
                            :isHideTitle="true" 
                            @approvalEntryCreated="approvalEntryCreated"/>
                    </n-modal>
                    </n-tab-pane>


                    <!-- Global PR Validation has moved to Integrations → PR Validation
                         sub-tab; it's conceptually integration plumbing, not a policy. -->

                    <n-tab-pane name="globalPolicyAssignment" tab="Global Policy Assignment" v-if="isOrgAdmin">
                        <OrgGlobalApprovalPolicyRules :orgUuid="orgResolved" :isWritable="isWritable"/>
                    </n-tab-pane>
                    <n-tab-pane name="actionGuards" tab="Action Guards" v-if="isOrgAdmin">
                        <ActionGuards scope="ORG" :uuid="orgResolved" :is-writable="isWritable"/>
                    </n-tab-pane>
                    <n-tab-pane name="integrity" tab="Build Integrity"
                        v-if="isOrgAdmin && myUser.installationType !== 'OSS'">
                        <IntegrityInbox :org-uuid="orgResolved"/>
                    </n-tab-pane>
                    <!-- No edition gate: the model catalogue and its pricing are CE-shared, as the
                         rest of the model ontology is. Admin-only because pricing is org-wide. -->
                    <n-tab-pane name="models" tab="Models" v-if="isOrgAdmin">
                        <AiModelCatalogueOfOrg :org-uuid="orgResolved"/>
                    </n-tab-pane>
                    </n-tabs>
                </div>
                <n-modal
                    v-model:show="showPopulateApprovalDefaultsModal"
                    preset="dialog"
                    :show-icon="false"
                    style="width: 90%; max-width: 900px;"
                >
                    <n-card
                        size="huge"
                        title="Populate Default Approval Setup"
                        :bordered="false"
                        role="dialog"
                        aria-modal="true"
                    >
                        <n-space vertical size="large">
                            <div>This will create the following default objects in order:</div>
                            <div>
                                <strong>Approval Roles</strong>
                                <div v-for="role in defaultApprovalSetup.roles" :key="role.id">{{ role.id }} - {{ role.displayView }}</div>
                            </div>
                            <div>
                                <strong>Approval Entries</strong>
                                <div v-for="entry in defaultApprovalSetup.entries" :key="entry.approvalName">{{ entry.approvalName }} - {{ entry.approvalRoles.join(', ') }}</div>
                            </div>
                            <div>
                                <strong>Approval Policies</strong>
                                <div v-for="policy in defaultApprovalSetup.policies" :key="policy.policyName" style="margin-bottom: 12px;">
                                    <div>{{ policy.policyName }}</div>
                                    <div>Entries: {{ policy.approvalEntries.join(', ') }}</div>
                                    <div>Actions:</div>
                                    <div v-for="event in defaultApprovalSetup.outputEvents" :key="`${policy.policyName}-${event.name}`">{{ event.name }} - {{ outputTriggerLifecycleOptions.find((opt: any) => opt.value === event.toReleaseLifecycle)?.label || event.toReleaseLifecycle }}</div>
                                    <div>Rules:</div>
                                    <div v-for="event in getDefaultPolicyInputEvents(policy.approvalEntries)" :key="`${policy.policyName}-${event.name}`">{{ event.name }}</div>
                                </div>
                            </div>
                            <div>
                                <strong>Evidence Mapping</strong>
                                <n-data-table
                                    :columns="defaultApprovalEvidenceColumns"
                                    :data="defaultApprovalEvidenceRows"
                                    :pagination="false"
                                    :row-key="dataTableRowKey"
                                />
                            </div>
                            <div>
                                You will be able to edit these approval roles, approval entries, approval policy, and triggers later.
                            </div>
                            <n-space>
                                <n-button type="primary" :loading="populateApprovalDefaultsProcessing" @click="populateApprovalDefaults">Create Defaults</n-button>
                                <n-button @click="showPopulateApprovalDefaultsModal = false" :disabled="populateApprovalDefaultsProcessing">Cancel</n-button>
                            </n-space>
                        </n-space>
                    </n-card>
                </n-modal>
            </n-tab-pane>

            <n-tab-pane name="committers" tab="Committers" v-if="myUser.installationType !== 'OSS'">
                <CommittersOfOrg :embedded="true"/>
            </n-tab-pane>

            <n-tab-pane name="users" tab="Users" v-if="isOrgAdmin">
                <div class="userBlock mt-4">
                    <n-input v-model:value="usersSearch" clearable class="mb-2" style="max-width: 420px"
                             placeholder="Search by uuid, name or email" data-testid="users-search" />
                    <h5>Users ({{ activeUsers.length }})</h5>
                    <n-data-table :columns="userFields" :data="shownActiveUsers" class="table-hover">
                        <template #empty><n-empty data-testid="users-empty" :description="usersEmptyText" /></template>
                    </n-data-table>
                    <n-modal
                        v-model:show="showOrgRegistryTokenModal"
                        preset="dialog"
                        :show-icon="false" >
                        <n-card style="width: 600px" size="huge" title="Organization Registry Token" :bordered="false"
                            role="dialog" aria-modal="true">
                            <div><strong>Username: </strong><n-input type="textarea" disabled v-model:value="robotName"
                                    rows="1" /></div>
                            <div><strong>Token (only displayed once): </strong><n-input type="textarea" disabled
                                    v-model:value="botToken" /></div>
                        </n-card>
                    </n-modal>
                    <n-form v-if="isOrgAdmin && myorg.type !== 'DEFAULT'" class="inviteUserForm" @submit="inviteUser">
                        <n-input-group class="mt-3">
                            <n-input id="settings-invite-user-email-input" v-model:value="invitee.email" required
                                placeholder="User Email" />
                            <n-select id="settings-invite-permissions-type-input" v-model:value="invitee.type" required
                                :options="permissionTypeSelections" />
                            <n-button :loading="processingMode" @click="inviteUser" type="info">Invite</n-button>
                        </n-input-group>
                    </n-form>
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        style="width: 90%;" 
                        :show="showOrgSettingsUserPermissionsModal"
                        @update:show="handleUserPermissionsModalClose"
                        @after-enter="blurActiveElement"
                    >
                        <template #header>
                            <div style="display: flex; align-items: center; gap: 8px;">
                                <span>User Permissions for {{ visibleAddress(selectedUser.email) }}</span>
                                <n-tooltip trigger="hover">
                                    <template #trigger>
                                        <n-icon size="18" style="cursor: help;">
                                            <QuestionMark />
                                        </n-icon>
                                    </template>
                                    These are permissions individually set for the user. The user may have additional permissions from the groups they are member of.
                                </n-tooltip>
                            </div>
                        </template>
                        <n-tabs type="line" v-model:value="userModalTab" data-testid="user-modal-tabs" v-tabs-a11y>
                            <n-tab-pane name="permissions" tab="Permissions">
                                <div style="height: 650px; overflow-y: auto; padding-right: 8px;">
                                    <ScopedPermissions
                                        v-model="userScopedPermissions"
                                        :org-uuid="orgResolved"
                                        :approval-roles="myorg.approvalRoles || []"
                                        :perspectives="perspectives"
                                        :products="orgProducts"
                                        :components="orgComponents"
                                        :instances="orgInstances"
                                        :clusters="orgClusters"
                                        :boards="orgBoards"
                                        :lock-org-type="selectedUser.uuid === myUser.uuid"
                                        :show-admin-approvals="true"
                                    />
                                    <n-space style="margin-top: 20px;" v-if="userPermissionsDirty">
                                        <n-button type="success" @click="updateUserPermissions">Save Permissions</n-button>
                                        <n-button type="warning" @click="editUser(selectedUser.email)">Reset Changes</n-button>
                                    </n-space>
                                </div>
                            </n-tab-pane>
                            <n-tab-pane v-if="showUserDangerZone" name="danger" tab="Danger zone" data-testid="user-modal-danger-zone">
                                <div style="padding-top: 16px;">
                                    <p>An inactivated user can no longer access the system. They can be reactivated later from the inactive users list.</p>
                                    <n-button type="error" @click="inactivateUser(selectedUser.uuid)">Inactivate User</n-button>
                                </div>
                            </n-tab-pane>
                        </n-tabs>
                    </n-modal>
                    <div v-if="myorg.type !== 'DEFAULT'">
                        <h6>Pending Invites</h6>
                        <n-data-table :columns="inviteeFields" :data="invitees" class="table-hover">
                        </n-data-table>
                    </div>
                    <div class="mt-4">
                        <h5>Inactive Users ({{ inactiveUsers.length }})</h5>
                        <n-data-table :columns="inactiveUserFields" :data="shownInactiveUsers" class="table-hover">
                            <template #empty><n-empty data-testid="users-empty" :description="usersEmptyText" /></template>
                        </n-data-table>
                    </div>
                </div>
            </n-tab-pane>

            <n-tab-pane v-if="isOrgAdmin" name="userGroups" tab="User Groups">
                <div class="userGroupBlock mt-4">
                    <h5>User Groups ({{ filteredUserGroups.length }})</h5>
                    <n-space align="center" style="margin-bottom: 12px;">
                        <n-switch v-model:value="showInactiveGroups" />
                        <span>Show Inactive Groups</span>
                    </n-space>
                    <n-data-table :columns="userGroupFields" :data="filteredUserGroups" :row-class-name="userGroupRowClassName" class="table-hover">
                    </n-data-table>
                    <n-form v-if="isOrgAdmin" class="createUserGroupForm" @submit="createUserGroup">
                        <n-input-group class="mt-3">
                            <n-input id="settings-create-user-group-name-input" v-model:value="newUserGroup.name" required
                                placeholder="User Group Name" />
                            <n-input id="settings-create-user-group-description-input" v-model:value="newUserGroup.description"
                                placeholder="Description (optional)" />
                            <n-button :loading="processingMode" @click="createUserGroup" type="info">Create Group</n-button>
                        </n-input-group>
                    </n-form>
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        style="width: 90%;" 
                        :show="showUserGroupPermissionsModal"
                        @update:show="handleUserGroupPermissionsModalClose"
                        :title="(restoreMode ? 'Restore User Group: ' : 'User Group Settings for ') + selectedUserGroup.name"
                        @after-enter="blurActiveElement"
                    >
                        <div style="height: 700px; overflow-y: auto; padding-right: 8px;">
                        <n-flex vertical>
                            <n-space style="margin-top: 20px; margin-bottom: 20px;">
                                <n-h5>
                                    <n-text depth="1">
                                        User Group Name
                                    </n-text>
                                </n-h5>
                                <n-input style="width: 500px;" v-model:value="selectedUserGroup.name" placeholder="" />
                            </n-space>
                            <n-space style="margin-bottom: 20px;">
                                <n-h5>
                                    <n-text depth="1">
                                        User Group Description
                                    </n-text>
                                </n-h5>
                                <n-input style="width: 400px;" v-model:value="selectedUserGroup.description" placeholder="Description" />
                            </n-space>
                            
                            <n-space style="margin-bottom: 20px;">
                                <n-h5>
                                    <n-text depth="1">
                                        Users Manually Added To Group:
                                    </n-text>
                                </n-h5>
                                <n-select
                                    v-model:value="selectedUserGroup.manualUsers"
                                    multiple
                                    :options="userOptions"
                                    placeholder="Select users to add to group"
                                    style="width: 100%; min-width: 400px;"
                                />
                            </n-space>

                            <n-space style="margin-bottom: 20px;">
                                <n-h5>
                                    <n-text depth="1">
                                        SSO Connected Groups:
                                    </n-text>
                                </n-h5>
                                <n-dynamic-input
                                    v-model:value="selectedUserGroup.connectedSsoGroups"
                                    :on-create="onCreateSsoGroup"
                                    placeholder="Add SSO group name"
                                />
                            </n-space>

                            <n-space style="margin-bottom: 20px;">
                                <n-h5>
                                    <n-text depth="1">
                                        Users inherited from SSO:
                                    </n-text>
                                </n-h5>
                                <n-select
                                    :value="selectedUserGroup.users || []"
                                    multiple
                                    :options="userOptions"
                                    placeholder="No inherited users"
                                    style="width: 100%; min-width: 400px;"
                                    disabled
                                />
                            </n-space>

                            <!-- Member Roles and Notification Channels lived here. A user group is a
                                 permission set again; who to contact and where a team is reachable
                                 belong to Team (Org Settings -> Teams). -->

                            <ScopedPermissions
                                v-model="userGroupScopedPermissions"
                                :org-uuid="orgResolved"
                                :approval-roles="myorg.approvalRoles || []"
                                :perspectives="perspectives"
                                :products="orgProducts"
                                :components="orgComponents"
                                :instances="orgInstances"
                                :clusters="orgClusters"
                                :boards="orgBoards"
                            />
                        </n-flex>
                        <n-space style="margin-top: 20px;">
                            <n-button v-if="restoreMode" type="success" @click="confirmRestoreUserGroup">Restore Group</n-button>
                            <template v-else-if="userGroupPermissionsDirty">
                                <n-button type="success" @click="updateUserGroup">Save Changes</n-button>
                                <n-button type="warning" @click="editUserGroup(selectedUserGroup.uuid)">Reset Changes</n-button>
                            </template>
                        </n-space>
                        </div>
                    </n-modal>

                </div>
            </n-tab-pane>

            <n-tab-pane v-if="isOrgAdmin" name="teams" tab="Teams">
                <TeamsOfOrg
                    :orguuid="orgResolved"
                    :isWritable="isWritable"
                    :components="allComponents" />
            </n-tab-pane>

            <n-tab-pane name="programmaticAccess" tab="Programmatic Access" v-if="isOrgAdmin">
                <n-tabs ref="programmaticTabsRef" type="line" show-scroll-button v-model:value="programmaticSubTab" size="medium" animated style="margin-bottom: 16px;" v-tabs-a11y>
                    <n-tab-pane name="freeFormKeys" tab="Free Form Keys">
                        <n-input v-model:value="freeFormKeysSearch" clearable class="mt-4" style="max-width: 460px"
                                 placeholder="Search keys by uuid, API id, declared name or notes" data-testid="keys-search-freeFormKeys" />
                        <div v-if="computedKeyRequests.length" class="programmaticAccessBlock mt-4">
                            <h5>Key Requests</h5>
                            <p class="subtle">Free Form keys members asked for. Review the proposed permissions, then approve or deny. Once approved, only the requester (the holder) can generate its secrets.</p>
                            <n-data-table :columns="keyRequestFields" :data="shownKeyRequests" :scroll-x="1520"
                                :row-key="dataTableRowKey" :pagination="keyRequestsPagination" class="table-hover" data-testid="key-requests-table">
                                <template #empty><n-empty data-testid="keys-empty-keyRequests" :description="keysEmptyText(freeFormKeysSearch)" /></template>
                            </n-data-table>
                        </div>
                        <div class="programmaticAccessBlock mt-4">
                            <!-- The create icon right of the heading, as the component view's Branch heading has it. -->
                            <h5 class="listHead" style="display: flex; align-items: center; gap: 8px;">
                                <span>Free Form Keys</span>
                                <n-icon v-if="isOrgAdmin" class="clickable" @click="genFreeFormApiKey"
                                    title="Create Free Form Key" size="20"><CirclePlus /></n-icon>
                            </h5>
                            <n-data-table :columns="freeFormKeyFields" :data="shownFreeFormKeys" :scroll-x="2000"
                                :row-key="dataTableRowKey" :pagination="freeFormKeysPagination" class="table-hover" data-testid="free-form-keys-table">
                                <template #empty><n-empty data-testid="keys-empty-freeFormKeys" :description="keysEmptyText(freeFormKeysSearch)" /></template>
                            </n-data-table>
                        </div>
                    </n-tab-pane>
                    <!-- Groups hold Free Form keys, so they sit beside them (formerly a top-level tab; old links land here). -->
                    <n-tab-pane v-if="isOrgAdmin" name="apiKeyGroups" tab="API Key Groups">
                        <ApiKeyGroupsOfOrg
                            :orguuid="orgResolved"
                            :isWritable="isWritable"
                            :groups="apiKeyGroups"
                            :supported="apiKeyGroupsSupported"
                            :keys="programmaticAccessKeys"
                            :approval-roles="myorg.approvalRoles || []"
                            :perspectives="perspectives"
                            :products="orgProducts"
                            :components="orgComponents"
                            :instances="orgInstances"
                            :clusters="orgClusters"
                            :boards="orgBoards"
                            :notify="notify"
                            @changed="loadApiKeyGroupsOfOrg" />
                    </n-tab-pane>
                    <n-tab-pane name="userKeys" tab="User Keys">
                        <n-input v-model:value="userKeysSearch" clearable class="mt-4" style="max-width: 460px"
                                 placeholder="Search keys by uuid, API id, declared name or notes" data-testid="keys-search-userKeys" />
                        <div class="programmaticAccessBlock mt-4">
                            <h5>User Keys</h5>
                            <p class="subtle">Personal keys that members create for themselves on their profile page. The permissions on a key are a ceiling: every call is also checked against the owner's own permissions at that moment, and the lower of the two wins.</p>
                            <n-data-table :columns="userKeyFields" :data="shownUserKeys" :scroll-x="1730"
                                :row-key="dataTableRowKey" :pagination="userKeysPagination" class="table-hover" data-testid="user-keys-table">
                                <template #empty><n-empty data-testid="keys-empty-userKeys" :description="keysEmptyText(userKeysSearch)" /></template>
                            </n-data-table>
                        </div>
                    </n-tab-pane>
                    <n-tab-pane name="scopedKeys" tab="Scoped Keys">
                        <n-input v-model:value="scopedKeysSearch" clearable class="mt-4" style="max-width: 460px"
                                 placeholder="Search keys by uuid, API id, declared name or notes" data-testid="keys-search-scopedKeys" />
                        <div class="programmaticAccessBlock mt-4">
                            <h5>Scoped Keys</h5>
                            <p class="subtle">Keys bound to one object: component, instance, cluster, organization-wide and approval keys.</p>
                            <n-data-table :columns="programmaticAccessFields" :data="shownScopedKeys" :scroll-x="1820"
                                :row-key="dataTableRowKey" :pagination="scopedKeysPagination" class="table-hover" data-testid="scoped-keys-table">
                                <template #empty><n-empty data-testid="keys-empty-scopedKeys" :description="keysEmptyText(scopedKeysSearch)" /></template>
                            </n-data-table>
                            <n-modal
                                preset="dialog"
                                :show-icon="false"
                                style="width: 90%;"
                                v-model:show="showOrgSettingsProgPermissionsModal">
                                <n-card size="huge"
                                    :title="'Set approval permissions for key: ' + apiKeyLabelOf(selectedKey.uuid, programmaticAccessKeys)" :bordered="false" role="dialog"
                                    aria-modal="true">

                                    <n-form>
                                        <n-form-item label='Approval Permissions:'>
                                            <n-checkbox-group id="modal-org-settings-programmatic-permissions-approval-checkboxes"
                                                v-model:value="selectedKey.approvals">
                                                <n-checkbox v-for="a in myorg.approvalRoles" :key="a.id" :value="a.id" :label="a.displayView" ></n-checkbox>
                                            </n-checkbox-group>
                                        </n-form-item>
                                        <n-form-item label='Notes:'>
                                            <n-input
                                                v-model:value="selectedKey.notes"
                                                type="textarea"
                                                placeholder="Notes"
                                            />
                                        </n-form-item>
                                        <n-button @click="updateKeyPermissions" type="success">Submit</n-button>
                                    </n-form>
                                </n-card>
                            </n-modal>
                        </div>
                    </n-tab-pane>
                    <n-tab-pane name="federatedIdentities" tab="Federated Identities">
                        <FederatedTrustRulesPanel ref="federatedPanel" :org-uuid="orgResolved" :notify="notify" :identities="computedFederatedIdentities"
                            :free-form-keys="computedFreeFormKeys" :can-manage="isOrgAdmin" :api-key-controls="apiKeyControls" @changed="loadProgrammaticAccessKeys(false)" />
                    </n-tab-pane>
                    <n-tab-pane name="externalKeys" tab="External Keys" v-if="teaProfilesAvailable(myUser?.installationType)">
                        <ExternalKeysPanel :org-uuid="orgResolved" :notify="notify" :is-org-admin="isOrgAdmin" />
                    </n-tab-pane>
                    <!-- Customers hold external keys, so they sit beside them (FDAW-25 3.12). -->
                    <n-tab-pane v-if="isOrgAdmin && teaProfilesAvailable(myUser?.installationType)" name="customers" tab="Customers">
                        <TeaCustomersPanel :org-uuid="orgResolved" :notify="notify" :is-org-admin="isOrgAdmin" :products="orgProducts" :components="orgComponents" :perspectives="perspectives" />
                    </n-tab-pane>
                </n-tabs>
                <ApiKeyPermissionsModal v-model:show="showKeyEditModal" :api-key="selectedEditKey" :sibling-keys="programmaticAccessKeys" :org-uuid="orgResolved" :notify="notify" :api-key-groups="apiKeyGroupsOfKey(apiKeyGroups, selectedEditKey?.uuid)" @saved="loadProgrammaticAccessKeys(false)" />
                <ApiKeyGroupMembershipModal v-model:show="showKeyGroupsModal" :api-key="keyGroupsKey" :groups="apiKeyGroups" :sibling-keys="programmaticAccessKeys" :org-uuid="orgResolved" :notify="notify" @saved="onKeyGroupsSaved" />
                <ApiKeyDeclareModal v-model:show="showDeclareModal" :api-key="declareKey" :sibling-keys="programmaticAccessKeys" :notify="notify" @saved="loadProgrammaticAccessKeys(false)" />
                <n-modal preset="dialog" :show-icon="false" style="width: 70%;" :show="showKeySessionsModal" @update:show="(v: boolean) => { if (!v) showKeySessionsModal = false }">
                    <template #header>CLI sessions on key {{ keySessionsKey ? keyLabelOf(keySessionsKey) : '' }}</template>
                    <p class="subtle">Active <code>rearm login</code> sessions acting as this key. Revoking signs that CLI out at once.</p>
                    <n-data-table :columns="keySessionFields" :data="keySessions" class="table-hover"></n-data-table>
                </n-modal>
            </n-tab-pane>

            <n-tab-pane name="perspectives" tab="Perspectives" v-if="myUser.installationType !== 'OSS'">
                <div class="perspectivesBlock mt-4">
                    <h5>Perspectives ({{ perspectives.length }})
                        <Icon v-if="isOrgAdmin" class="clickable addIcon" size="25" title="Create Perspective" @click="showCreatePerspectiveModal = true">
                            <CirclePlus />
                        </Icon>
                    </h5>
                    <n-data-table :columns="perspectiveFields" :data="perspectives" class="table-hover">
                    </n-data-table>
                    <n-modal
                        v-model:show="showCreatePerspectiveModal"
                        preset="dialog"
                        :show-icon="false"
                        style="width: 600px;">
                        <n-card size="huge" title="Create Perspective" :bordered="false"
                            role="dialog" aria-modal="true">
                            <n-form @submit.prevent="createPerspective">
                                <n-form-item label="Perspective Name" label-placement="top">
                                    <n-input
                                        v-model:value="newPerspective.name"
                                        placeholder="Enter perspective name"
                                        required />
                                </n-form-item>
                                <n-space>
                                    <n-button :loading="processingMode" @click="createPerspective" type="success">Create</n-button>
                                    <n-button type="error" @click="resetCreatePerspective">Cancel</n-button>
                                </n-space>
                            </n-form>
                        </n-card>
                    </n-modal>
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        v-model:show="showPerspectiveGuardsModal"
                        style="width: 900px;">
                        <n-card size="huge" :bordered="false" role="dialog" aria-modal="true"
                            :title="'Action Guards of Perspective: ' + selectedPerspectiveName">
                            <ActionGuards
                                v-if="showPerspectiveGuardsModal"
                                scope="PERSPECTIVE"
                                :uuid="selectedPerspectiveUuid"
                                :org-uuid="orgResolved"
                                :is-writable="isOrgAdmin"/>
                        </n-card>
                    </n-modal>
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        v-model:show="showPerspectiveTeaModal"
                        style="width: 900px;">
                        <n-card size="huge" :bordered="false" role="dialog" aria-modal="true"
                            :title="'TEA profile of perspective: ' + selectedPerspectiveName">
                            <!-- A product-derived perspective is the product: its TEA profile is the
                                 product component's COMPONENT-scope row (TEA-2 design 3.2). -->
                            <TeaProfileEditor
                                v-if="showPerspectiveTeaModal"
                                ref="perspectiveTeaEditor"
                                :org-uuid="orgResolved"
                                :scope="selectedPerspectiveType === 'PRODUCT' ? 'COMPONENT' : 'PERSPECTIVE'"
                                :object-uuid="selectedPerspectiveUuid"
                                :object-name="selectedPerspectiveName"
                                :object-is-product="selectedPerspectiveType === 'PRODUCT'"
                                :is-writable="isOrgAdmin"
                                :is-org-admin="isOrgAdmin"
                                :installation-type="myUser.installationType"/>
                            <!-- TEA-30: the perspective's SBOM profile overrides and package settings. -->
                            <n-collapse v-if="showPerspectiveTeaModal" class="mt-3">
                                <n-collapse-item title="SBOM profiles of this perspective" name="sbom-profiles">
                                    <SbomProfileOverrides
                                        :org-uuid="orgResolved"
                                        :scope="selectedPerspectiveType === 'PRODUCT' ? 'COMPONENT' : 'PERSPECTIVE'"
                                        :object-uuid="selectedPerspectiveUuid"
                                        :object-name="selectedPerspectiveName"
                                        :object-is-product="selectedPerspectiveType === 'PRODUCT'"
                                        :is-writable="isOrgAdmin"
                                        :installation-type="myUser.installationType"
                                        :names="perspectiveNamesMap"
                                        @changed="reloadPerspectiveSbomConsumers" />
                                </n-collapse-item>
                                <n-collapse-item v-if="regulatoryPackagesAvailable(myUser.installationType) && fdaSwitch.offered"
                                    title="Package settings of this perspective" name="package-settings">
                                    <PackageSettingsEditor
                                        ref="perspectivePackageEditor"
                                        :org-uuid="orgResolved"
                                        :scope="selectedPerspectiveType === 'PRODUCT' ? 'COMPONENT' : 'PERSPECTIVE'"
                                        :object-uuid="selectedPerspectiveUuid"
                                        :object-name="selectedPerspectiveName"
                                        :object-is-product="selectedPerspectiveType === 'PRODUCT'"
                                        :is-writable="isOrgAdmin"
                                        :installation-type="myUser.installationType"
                                        :names="perspectiveNamesMap" />
                                </n-collapse-item>
                            </n-collapse>
                        </n-card>
                    </n-modal>
                    <n-modal
                        preset="dialog"
                        :show-icon="false"
                        v-model:show="showPerspectiveComponentsModal"
                        style="width: 900px;">
                        <n-card size="huge" :bordered="false"
                            role="dialog" aria-modal="true">
                            <template #header>
                                <div style="display: flex; align-items: center; gap: 10px;">
                                    <span>Components and Products of Perspective: {{ selectedPerspectiveName }}</span>
                                    <n-icon v-if="isOrgAdmin && selectedPerspectiveType !== 'PRODUCT'" class="clickable"
                                        @click="showAddComponentToPerspectiveModal = true" title="Add Component" size="24"><CirclePlus /></n-icon>
                                    <n-icon v-if="isOrgAdmin && selectedPerspectiveType !== 'PRODUCT'" class="clickable"
                                        @click="showAddProductToPerspectiveModal = true" title="Add Product" size="24"><FolderPlus /></n-icon>
                                </div>
                            </template>
                            <n-data-table
                                v-if="perspectiveComponents && perspectiveComponents.length > 0"
                                :columns="perspectiveComponentColumns"
                                :data="perspectiveComponents"
                                class="table-hover" />
                            <div v-else>
                                No Components or Products Connected with this perspective
                            </div>
                        </n-card>
                    </n-modal>
                    <n-modal
                        v-model:show="showAddComponentToPerspectiveModal"
                        preset="dialog"
                        :show-icon="false"
                        style="width: 600px;">
                        <n-card size="huge" title="Add Component to Perspective" :bordered="false"
                            role="dialog" aria-modal="true">
                            <n-form>
                                <n-form-item label="Select Component" label-placement="top">
                                    <n-select
                                        v-model:value="selectedComponentToAdd"
                                        :options="availableComponentsOptions"
                                        placeholder="Select a component"
                                        filterable />
                                </n-form-item>
                                <n-space>
                                    <n-button :loading="processingMode" @click="addComponentToPerspective" type="success">Add</n-button>
                                    <n-button type="error" @click="showAddComponentToPerspectiveModal = false">Cancel</n-button>
                                </n-space>
                            </n-form>
                        </n-card>
                    </n-modal>
                    <n-modal
                        v-model:show="showAddProductToPerspectiveModal"
                        preset="dialog"
                        :show-icon="false"
                        style="width: 600px;">
                        <n-card size="huge" title="Add Product to Perspective" :bordered="false"
                            role="dialog" aria-modal="true">
                            <n-form>
                                <n-form-item label="Select Product" label-placement="top">
                                    <n-select
                                        v-model:value="selectedProductToAdd"
                                        :options="availableProductsOptions"
                                        placeholder="Select a product"
                                        filterable />
                                </n-form-item>
                                <n-space>
                                    <n-button :loading="processingMode" @click="addProductToPerspective" type="success">Add</n-button>
                                    <n-button type="error" @click="showAddProductToPerspectiveModal = false">Cancel</n-button>
                                </n-space>
                            </n-form>
                        </n-card>
                    </n-modal>
                    <n-modal
                        v-model:show="showEditPerspectiveModal"
                        preset="dialog"
                        :show-icon="false"
                        style="width: 600px;">
                        <n-card size="huge" title="Edit Perspective" :bordered="false"
                            role="dialog" aria-modal="true">
                            <n-form @submit.prevent="updatePerspectiveName">
                                <n-form-item label="Perspective Name" label-placement="top">
                                    <n-input
                                        v-model:value="editingPerspective.name"
                                        placeholder="Enter perspective name"
                                        required />
                                </n-form-item>
                                <n-space>
                                    <n-button :loading="processingMode" @click="updatePerspectiveName" type="success">Save Name</n-button>
                                    <n-button type="error" @click="cancelEditPerspective">Cancel</n-button>
                                </n-space>

                                <n-divider style="margin: 16px 0;" />
                                <h6 style="margin-bottom: 8px;">sid PURL Override</h6>
                                <p class="text-muted" style="margin-bottom: 12px; font-size: 0.9em;">
                                    Override sid PURL emission for components belonging to this perspective.
                                    Only honored under "Enabled — flexible" org mode (D3) and only on real perspectives.
                                </p>
                                <n-form-item label="Override" label-placement="top">
                                    <n-select
                                        v-model:value="editingPerspective.sidPurlOverride"
                                        :options="sidPurlOverrideOptions"
                                        :disabled="perspectiveSidOverrideLocked"
                                        style="max-width: 400px;" />
                                </n-form-item>
                                <p v-if="perspectiveSidOverrideLocked" class="text-muted" style="font-size: 0.85em; margin-top: -8px; margin-bottom: 12px;">
                                    {{ perspectiveSidOverrideLockedReason }}
                                </p>
                                <n-form-item label="Authority Segments (optional)" label-placement="top">
                                    <n-dynamic-input
                                        v-model:value="editingPerspective.sidAuthoritySegments"
                                        :on-create="() => ''"
                                        :disabled="isProductDerivedPerspective"
                                        placeholder='e.g. "tenant.example.com"' />
                                </n-form-item>
                                <n-space>
                                    <n-button
                                        :loading="savingPerspectiveSid"
                                        :disabled="isProductDerivedPerspective"
                                        @click="savePerspectiveSid"
                                        type="primary">
                                        Save sid Override
                                    </n-button>
                                </n-space>
                            </n-form>
                        </n-card>
                    </n-modal>
                </div>
            </n-tab-pane>
            <!-- FDAW-61: the organisation's SBOM overlay rules. Every member may open it (read-only with the sentence
                 without organization write); in neither adminOnlyTabs nor proOnlyTabs, CE serves the rule wire. -->
            <n-tab-pane name="sbomRules" tab="SBOM Rules">
                <OverlayRulesPanel :org-uuid="orgResolved" :can-write-org="canWriteOrgRules"
                    :prefill="rulePrefillFromQuery(route.query)" />
            </n-tab-pane>
            <n-tab-pane name="adminSettings" tab="Admin Settings" v-if="isOrgAdmin">
                <!-- The organization-wide settings, one sub-tab per area (?adminTab=, like the Audit sub-tabs).
                     SBOM Profiles and Transparency Exchange API show on every edition (CE: the single
                     `default` SBOM profile); Regulatory is Pro only. -->
                <n-tabs ref="adminTabsRef" type="line" show-scroll-button :value="adminSubTab" @update:value="handleAdminSubTabSwitch" size="medium" animated style="margin-bottom: 16px;" v-tabs-a11y>
                    <n-tab-pane name="general" tab="General">
                        <div class="adminSettingsBlock mt-4">
                            <h5>Violation Ignore Regexes</h5>
                            <p class="text-muted">Configure regex patterns to ignore specific violations. Matching violations will be excluded from reports.</p>
                    
                            <n-form>
                                <n-form-item label="License Violation Ignore Patterns">
                                    <n-dynamic-input
                                        v-model:value="ignoreViolation.licenseViolationRegexIgnore"
                                        placeholder="Enter regex pattern"
                                        :min="0"
                                    />
                                </n-form-item>
                        
                                <n-form-item label="Security Violation Ignore Patterns">
                                    <n-dynamic-input
                                        v-model:value="ignoreViolation.securityViolationRegexIgnore"
                                        placeholder="Enter regex pattern"
                                        :min="0"
                                    />
                                </n-form-item>
                        
                                <n-form-item label="Operational Violation Ignore Patterns">
                                    <n-dynamic-input
                                        v-model:value="ignoreViolation.operationalViolationRegexIgnore"
                                        placeholder="Enter regex pattern"
                                        :min="0"
                                    />
                                </n-form-item>
                        
                                <n-space>
                                    <n-button type="primary" @click="saveIgnoreViolation" :loading="savingIgnoreViolation">
                                        Save Ignore Patterns
                                    </n-button>
                                </n-space>
                            </n-form>
                        </div>
                        <div class="adminSettingsBlock mt-4" v-if="isOrgAdmin">
                            <h5>Agent Review Items</h5>
                            <p class="text-muted">How many priority levels the review item index of a review or test round may use.</p>
                            <n-form>
                                <n-form-item label="Priority levels">
                                    <n-input-number v-model:value="orgSettings.reviewItemPriorityLevels"
                                                    :min="1" :max="10" style="width: 120px;"/>
                                    <span class="ml-2 text-muted">
                                        1 is highest. Validated when a document is published, so lowering
                                        this leaves older rounds carrying higher numbers — they are still
                                        shown rather than hidden.
                                    </span>
                                </n-form-item>
                            </n-form>
                        </div>
                        <div class="adminSettingsBlock mt-4" v-if="isOrgAdmin">
                            <h5>Agent Sessions</h5>
                            <p class="text-muted">How long an agent session may make no calls before it is closed.</p>
                            <n-form>
                                <n-form-item label="Idle close (hours)">
                                    <n-input-number v-model:value="orgSettings.agentSessionIdleCloseHours"
                                                    :min="IDLE_CLOSE_HOURS_MIN" :max="IDLE_CLOSE_HOURS_MAX" style="width: 120px;"/>
                                    <span class="ml-2 text-muted">
                                        Any call with a session's id counts as activity. The session is warned two hours
                                        before it closes (half the window when shorter); one that holds a task or a
                                        coordinator seat is given twice the window. Its tasks go back to the queue.
                                    </span>
                                </n-form-item>
                            </n-form>
                        </div>
                        <div class="adminSettingsBlock mt-4">
                            <h5>Finding Analysis Settings</h5>
                            <p class="text-muted">Configure requirements for vulnerability finding analysis creation.</p>

                            <n-form>
                                <n-form-item label="Justification Mandatory">
                                    <n-switch v-model:value="orgSettings.justificationMandatory" />
                                    <span class="ml-2 text-muted">{{ orgSettings.justificationMandatory ? 'Justification is required when creating finding analysis' : 'Justification is optional when creating finding analysis' }}</span>
                                </n-form-item>

                                <!-- Support disclosure export decides what every BOM export carries, FDA or
                                     not, so it stays in General (FDAW-174 3.3.1); the four submission and
                                     labeling texts it once sat after moved to the Regulatory sub-tab. -->
                                <!-- Hidden entirely on a backend that does not declare the field --
                                     a CE mirror before the deferred sync. Offering a switch whose
                                     write the server would reject is worse than not offering it. -->
                                <div v-if="supportInjectionSupported" style="margin-top: 18px;">
                                    <h4 style="margin-bottom: 2px;">Support disclosure export</h4>
                                    <!-- The switch is ADJACENT to the words it controls, not in a
                                         form-item label column that pushed it to the far right with
                                         760px of whitespace between the two. A control that far from
                                         its label is one an operator has to aim at. -->
                                    <n-space align="center" :size="10" style="margin: 8px 0 4px;">
                                        <n-switch v-model:value="supportInjectionEnabled"
                                            :disabled="savingOrgSettings" />
                                        <span>Carry support attestations in BOM exports</span>
                                    </n-space>
                                    <span class="text-muted" style="display: block; max-width: 760px;">
                                        Off by default. When on, BOM exports carry this
                                        organization's support attestations &mdash; the artifact
                                        download, the SPDX-augmented download and the release SBOM
                                        export. The raw artifact download never carries them.
                                        <strong>Forged support properties are always removed,
                                        whatever this is set to</strong>; this controls only
                                        whether our own attestations are added.
                                    </span>
                                </div>

                                <!-- License seats (TPF-168): read by the server from the DEFAULT
                                     organization only, so the control shows only there. -->
                                <div v-if="myorg?.type === 'DEFAULT'" style="margin-top: 18px;" data-testid="sso-users-without-role-block">
                                    <h4 style="margin-bottom: 2px;">SSO users without a role</h4>
                                    <n-radio-group v-model:value="ssoUsersWithoutRole" :disabled="savingOrgSettings"
                                        name="ssoUsersWithoutRole" style="margin: 8px 0 4px;">
                                        <n-space>
                                            <n-radio v-for="o in SSO_USERS_WITHOUT_ROLE_OPTIONS" :key="o.value" :value="o.value">{{ o.label }}</n-radio>
                                        </n-space>
                                    </n-radio-group>
                                    <span class="text-muted" style="display: block; max-width: 760px;">
                                        What a first single sign-on whose groups claim matches no
                                        SSO-connected user group of this organization, and who holds no
                                        pending invitation, does. Refuse: no account is created and the
                                        person is told no ReARM role is assigned. Create: the account is
                                        created with no role; it holds no license seat.
                                    </span>
                                </div>

                                <n-divider style="margin: 22px 0 10px;" />

                                <n-form-item>
                                    <template #label>
                                        <span style="display: inline-flex; align-items: center; gap: 6px;">
                                            <span>VEX Compliance Framework</span>
                                            <n-tooltip trigger="hover" placement="right">
                                                <template #trigger>
                                                    <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                </template>
                                                <div style="max-width: 700px; white-space: pre-line;">CycloneDX is always the baseline data model. A compliance framework layers extra validation rules on vulnerability analysis create/update:
        - None: no extra rules (pure CycloneDX baseline).
        - CISA: CISA VEX minimum requirements — NOT_AFFECTED requires a Justification or Details (impact statement); EXPLOITABLE requires a Response or Recommendation.

        Spec: https://www.cisa.gov/sites/default/files/2023-04/minimum-requirements-for-vex-508c.pdf</div>
                                            </n-tooltip>
                                        </span>
                                    </template>
                                    <div style="display: flex; flex-direction: column; width: 100%;">
                                        <n-select
                                            v-model:value="orgSettings.vexComplianceFramework"
                                            :options="vexComplianceFrameworkOptions"
                                            style="max-width: 480px;" />
                                        <span class="text-muted" style="margin-top: 4px;">
                                            {{ orgSettings.vexComplianceFramework === 'CISA'
                                                ? 'CISA VEX rules enforced on create/update.'
                                                : 'No framework rules enforced (CycloneDX baseline).' }}
                                        </span>
                                    </div>
                                </n-form-item>

                                <n-form-item>
                                    <template #label>
                                        <span style="display: inline-flex; align-items: center; gap: 6px;">
                                            <span>Branch Suffix Mode</span>
                                            <n-tooltip trigger="hover" placement="right">
                                                <template #trigger>
                                                    <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                </template>
                                                <div style="max-width: 700px; white-space: pre-line;">{{ branchSuffixModeTooltip }}</div>
                                            </n-tooltip>
                                        </span>
                                    </template>
                                    <div style="display: flex; flex-direction: column; width: 100%;">
                                        <n-select
                                            v-model:value="orgSettings.branchSuffixMode"
                                            :options="orgBranchSuffixModeOptions"
                                            style="max-width: 480px;" />
                                        <span class="text-muted" style="margin-top: 4px;">Current: {{ branchSuffixModeLabels[orgSettings.branchSuffixMode] }}</span>
                                    </div>
                                </n-form-item>

                                <n-divider style="margin: 12px 0;" />
                                <h6 style="margin-bottom: 8px;">Software Identification (sid PURL)</h6>
                                <p class="text-muted" style="margin-bottom: 12px;">
                                    sid is a CPE-successor PURL type for vendor-asserted software identity.
                                    <strong>Enabling sid is forward-only</strong> — releases created before the
                                    toggle keep their existing identifiers unchanged. EXTERNAL components
                                    never receive a platform-stamped sid PURL.
                                </p>

                                <n-form-item>
                                    <template #label>
                                        <span style="display: inline-flex; align-items: center; gap: 6px;">
                                            <span>sid PURL Mode</span>
                                            <n-tooltip trigger="hover" placement="right">
                                                <template #trigger>
                                                    <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                </template>
                                                <div style="max-width: 700px; white-space: pre-line;">{{ sidPurlModeTooltip }}</div>
                                            </n-tooltip>
                                        </span>
                                    </template>
                                    <div style="display: flex; flex-direction: column; width: 100%;">
                                        <n-select
                                            v-model:value="orgSettings.sidPurlMode"
                                            :options="sidPurlModeOptions"
                                            style="max-width: 480px;" />
                                        <span class="text-muted" style="margin-top: 4px;">
                                            Current: {{ sidPurlModeLabels[orgSettings.sidPurlMode] }}
                                        </span>
                                    </div>
                                </n-form-item>

                                <n-form-item v-if="sidPurlIsEnabled">
                                    <template #label>
                                        <span style="display: inline-flex; align-items: center; gap: 6px;">
                                            <span>
                                                Authority Segments
                                                <span v-if="sidPurlSegmentsRequired" style="color: #d03050;">*</span>
                                            </span>
                                            <n-tooltip trigger="hover" placement="right">
                                                <template #trigger>
                                                    <n-icon size="16" style="cursor: help;"><QuestionMark /></n-icon>
                                                </template>
                                                <div style="max-width: 700px; white-space: pre-line;">{{ sidPurlAuthorityTooltip }}</div>
                                            </n-tooltip>
                                        </span>
                                    </template>
                                    <div style="display: flex; flex-direction: column; width: 100%; max-width: 600px;">
                                        <n-dynamic-input
                                            v-model:value="orgSettings.sidAuthoritySegments"
                                            :on-create="() => ''"
                                            placeholder='e.g. "reliza.io" or "Acme Robotics"' />
                                        <span class="text-muted" style="margin-top: 4px;">
                                            First segment is the authority; subsequent segments are publisher / business unit / product line.
                                        </span>
                                        <span v-if="sidPurlAuthorityRegistryWarning" class="text-warning" style="margin-top: 4px; color: #f0a020;">
                                            The first segment has no dot — the upstream sid spec requires registry-form authorities to be registered in the PURL registry. Domain-form authorities (e.g. <code>reliza.io</code>) are self-asserted and don't need registration.
                                        </span>
                                    </div>
                                </n-form-item>

                                <n-space>
                                    <n-button type="primary" @click="saveOrgSettings" :loading="savingOrgSettings">
                                        Save Settings
                                    </n-button>
                                </n-space>
                            </n-form>
                        </div>
                        <!-- SCORE-42: the organization's default declared licence, written on the SBOM nodes
                             ReARM makes. Its own block and its own documents, not fields of the form above:
                             the CE mirror lacks them, and the form's mutation response must stay valid there.
                             Hidden for the session once the panel's read is refused as schema drift. -->
                        <div v-if="declaredLicenseSupported" class="adminSettingsBlock mt-4" data-testid="org-default-license-block">
                            <OrgDeclaredLicensePanel :org-uuid="orgResolved" :can-manage="isOrgAdmin" :notify="notify" @unsupported="markDeclaredLicenseUnsupported" />
                        </div>
                        <div v-else class="adminSettingsBlock mt-4 text-muted" data-testid="org-default-license-unsupported">{{ UNSUPPORTED_NOTE }}</div>
                        <!-- SCORE-35: the organization's SBOM signing key, beside the support disclosure
                             because both decide what an export carries. Its own block, not a field of the
                             form above: four mutations of its own and no Save. Hidden for the session once
                             the panel's list query is refused as schema drift (a server older than the feature). -->
                        <div v-if="sbomSigningSupported" class="adminSettingsBlock mt-4" data-testid="sbom-signing-block">
                            <SbomSigningKeysPanel :org-uuid="orgResolved" :can-manage="isOrgAdmin" :notify="notify" @unsupported="markSbomSigningUnsupported" />
                        </div>
                        <div v-else class="adminSettingsBlock mt-4 text-muted" data-testid="sbom-signing-unsupported">{{ UNSUPPORTED_TEXT }}</div>
                        <div class="adminSettingsBlock mt-4" data-testid="org-default-view-block">
                            <h5>Default View</h5>
                            <p class="text-muted">The view (Security or DevOps) users of this organization land on. A user's own choice in the header, remembered in their browser, overrides this.</p>
                            <n-form>
                                <n-form-item label="Default View">
                                    <n-select
                                        v-model:value="orgDefaultView"
                                        :options="defaultViewOptions"
                                        style="max-width: 240px;"
                                        data-testid="org-default-view-select" />
                                </n-form-item>
                                <n-space>
                                    <n-button type="primary" @click="saveOrgDefaultView" :loading="savingOrgDefaultView" data-testid="org-default-view-save">
                                        Save Default View
                                    </n-button>
                                </n-space>
                            </n-form>
                        </div>
                    </n-tab-pane>
                    <n-tab-pane name="terminology" tab="Terminology">
                        <div class="terminologyBlock mt-4">
                            <h5>Custom Terminology</h5>
                            <p class="text-muted">Customize the labels used throughout the application for your organization.</p>
                            <n-form :model="terminologyForm" label-placement="left" label-width="200px" style="max-width: 500px;">
                                <n-form-item label="Feature Set Label" path="featureSetLabel">
                                    <n-input 
                                        v-model:value="terminologyForm.featureSetLabel" 
                                        placeholder="Feature Set"
                                        maxlength="50"
                                        show-count
                                    />
                                </n-form-item>
                                <n-space>
                                    <n-button type="success" @click="saveTerminology" :loading="savingTerminology">Save</n-button>
                                    <n-button type="warning" @click="resetTerminology">Reset to Default</n-button>
                                </n-space>
                            </n-form>
                        </div>
                    </n-tab-pane>
                    <n-tab-pane name="sbomProfiles" tab="SBOM Profiles" v-if="teaProfilesAvailable(myUser.installationType)">
                        <SbomProfilesPanel
                            :org-uuid="orgResolved"
                            :is-org-admin="isOrgAdmin"
                            :installation-type="myUser.installationType"
                            :perspectives="perspectives"
                            :components="teaNamedObjects" />
                    </n-tab-pane>
                    <n-tab-pane name="regulatory" tab="Regulatory" v-if="regulatoryPackagesAvailable(myUser.installationType)">
                        <FdaPremarketSwitchSetting
                            :org-uuid="orgResolved"
                            :is-org-admin="isOrgAdmin"
                            :installation-type="myUser.installationType"
                            @changed="applyFdaSwitch" />
                        <!-- FDAW-174: the four organization texts have their own titled section on the
                             Regulatory sub-tab and their own Save; they are no longer part of General. -->
                        <div class="adminSettingsBlock mt-4" data-testid="org-submission-texts-block">
                            <!-- FDA-Readiness-1 7f. These four are rendered into the generated
                                 submission and labeling documents. No default text ships: they
                                 are the manufacturer's own commitments, and words nobody here
                                 wrote going out over their name is the failure the whole
                                 feature exists to avoid. -->
                            <h5 id="submission-labeling-text" style="display: inline-flex; align-items: center;">
                                Submission and labeling text
                                <!-- The heading no longer says FDA; the tooltip does. "FDA" on
                                     the heading made a general-purpose settings section look
                                     like a regulator-specific one to every operator who is not
                                     preparing a submission, while the text itself -- support
                                     commitments and risk statements -- is ordinary product
                                     labeling. What it is FOR still has to be discoverable, so it
                                     moved one hover away rather than disappearing. -->
                                <n-tooltip trigger="hover" style="max-width: 380px;">
                                    <template #trigger>
                                        <n-icon size="14" style="margin-left: 6px; vertical-align: middle; cursor: help; color: #8a8a8a;">
                                            <QuestionMark />
                                        </n-icon>
                                    </template>
                                    Used in the documents ReARM generates for FDA premarket cybersecurity submissions and device labeling
                                </n-tooltip>
                            </h5>
                            <p class="text-muted" style="max-width: 760px;">
                                Written once here, rendered into every generated document. A
                                document whose required text is missing is <strong>not
                                generated</strong> rather than generated with the section
                                blank &mdash; on a submission a reviewer expects gaps, but on a
                                patient-facing statement a silent gap is itself misleading.
                                To remove text, clear the box and save &mdash; an emptied field
                                is recorded as deliberately blank, and a field you do not touch
                                is left exactly as it was.
                            </p>

                            <n-form>
                                <n-form-item label="Cover summary template (submission)">
                                    <div style="display: flex; flex-direction: column; width: 100%;">
                                        <n-input v-model:value="orgSettings.fdaAssessmentNarrative"
                                            :disabled="savingOrgSettings" :maxlength="FDA_PROSE_MAX_LENGTH" show-count
                                            type="textarea" :rows="5" style="max-width: 760px;"
                                            placeholder="Example: A short summary of the device software in this release and of what its package contains." />
                                        <span class="text-muted" style="margin-top: 4px; max-width: 760px;">
                                            The starting text for each release's cover summary: the
                                            manufacturer's own summary of the release and its package,
                                            printed unchanged as the package's cover summary document.
                                            It has no fixed eSTAR slot; use it in a cover letter or to
                                            introduce the cybersecurity documents. It is not the
                                            justification for missing information, which ReARM generates
                                            from the package SBOM. Finalize needs each release's own
                                            cover summary, different from this template.
                                        </span>
                                    </div>
                                </n-form-item>

                                <n-form-item label="Patches may cease at end of support (labeling)">
                                    <n-input v-model:value="orgSettings.fdaPatchesMayCeaseStatement"
                                            :disabled="savingOrgSettings" :maxlength="FDA_PROSE_MAX_LENGTH" show-count
                                        type="textarea" :rows="3" style="max-width: 760px;"
                                        placeholder="Example: After end of support, security patches and software updates may no longer be provided." />
                                </n-form-item>

                                <n-form-item label="Risk-transfer process reference (labeling)">
                                    <div style="display: flex; flex-direction: column; width: 100%;">
                                        <n-input v-model:value="orgSettings.fdaRiskTransferProcessRef"
                                            :disabled="savingOrgSettings" :maxlength="FDA_PROSE_MAX_LENGTH" show-count
                                            style="max-width: 760px;"
                                            placeholder="Example: DHF-PROC-4471 rev C, or a URL to the controlled document" />
                                        <span class="text-muted" style="margin-top: 4px; max-width: 760px;">
                                            A <strong>reference</strong>, not the process itself.
                                            Pasting the process here creates a second, unversioned
                                            copy that will drift from the controlled original.
                                        </span>
                                    </div>
                                </n-form-item>

                                <n-form-item label="Risk increases over time (labeling)">
                                    <n-input v-model:value="orgSettings.fdaRiskIncreasesNotice"
                                            :disabled="savingOrgSettings" :maxlength="FDA_PROSE_MAX_LENGTH" show-count
                                        type="textarea" :rows="3" style="max-width: 760px;"
                                        placeholder="Example: Cybersecurity risk to users can be expected to increase after end of support." />
                                </n-form-item>
                            </n-form>
                            <p data-testid="fda-prose-tea-note" class="text-muted" style="max-width: 760px;">{{ FDA_PROSE_TEA_NOTE }}</p>
                            <n-button type="primary" data-testid="org-submission-texts-save" :loading="savingOrgSettings"
                                :disabled="!submissionTextsDirty" @click="saveSubmissionTexts">Save texts</n-button>
                        </div>
                        <div class="mt-4" data-testid="org-regulatory-block">
                            <template v-if="fdaSwitch.offered">
                                <!-- FDAW-535: collapsed on every visit, its defaults fit most organizations.
                                     The show directive mounts the editor on the first expand and then keeps it
                                     mounted, so collapsing never drops an unsaved edit. -->
                                <n-collapse data-testid="org-package-settings-collapse">
                                    <n-collapse-item title="Regulatory package settings" name="package-settings" display-directive="show">
                                        <PackageSettingsEditor
                                            :org-uuid="orgResolved"
                                            scope="ORGANIZATION"
                                            :is-writable="isOrgAdmin"
                                            :installation-type="myUser.installationType"
                                            :names="perspectiveNamesMap" />
                                    </n-collapse-item>
                                </n-collapse>
                            </template>
                            <SubmissionSecondConfirmerSetting
                                :org-uuid="orgResolved"
                                :is-writable="isOrgAdmin" />
                            <RegistryHashSetting
                                :org-uuid="orgResolved"
                                :is-org-admin="isOrgAdmin" />
                        </div>
                    </n-tab-pane>
                    <n-tab-pane name="tea" tab="Transparency Exchange API" v-if="teaProfilesAvailable(myUser.installationType)">
                        <TeaOrgPanel
                            :org-uuid="orgResolved"
                            :is-org-admin="isOrgAdmin"
                            :installation-type="myUser.installationType"
                            :perspectives="perspectives"
                            :components="teaNamedObjects" />
                    </n-tab-pane>
                </n-tabs>
            </n-tab-pane>
            <n-tab-pane name="audit" tab="Audit" v-if="isOrgAdmin">
                <n-tabs type="segment" :value="auditSubTab" @update:value="handleAuditSubTabSwitch" size="medium" animated style="margin-bottom: 16px;" v-tabs-a11y>
                    <n-tab-pane name="downloadLog" tab="Download Log">
                        <DownloadLogView />
                    </n-tab-pane>
                    <!-- Every edition: CE delivers to Slack / Teams / Webhook, and
                         this is the only surface that answers "did it actually
                         send?". The channel cards deep-link straight here. -->
                    <n-tab-pane name="deliveryHistory" tab="Delivery History">
                        <NotificationHistory
                            :orguuid="orgResolved"
                            :initial-channel-uuid="(route.query.historyChannel as string) || null"
                            :initial-event-uuid="(route.query.historyEvent as string) || null"
                            :initial-status="(route.query.historyStatus as string) || null"
                            :initial-subscription-uuid="(route.query.historySubscription as string) || null"
                            :key="`hist-${route.query.historyChannel || ''}-${route.query.historyEvent || ''}-${route.query.historyStatus || ''}-${route.query.historySubscription || ''}`"
                        />
                    </n-tab-pane>
                </n-tabs>
            </n-tab-pane>
            <n-tab-pane v-if="upstreamAvailable" name="upstreamSources" tab="Upstream Sources">
                <upstream-sources-panel :org-uuid="orgResolved" :is-org-admin="isOrgAdmin" :notify="notify" />
            </n-tab-pane>
        </n-tabs>
        <n-modal 
            v-model:show="showCreateResourceGroupModal"
            preset="dialog"
            style="width: 90%; height: 130px;"
            :show-icon="false" >
            <n-input-group style="margin-top: 30px;">
                <n-input v-model:value="newappname" type="text" placeholder="Name of the resourceGroup" />
                <n-button type="success" @click="createApp">Create resourceGroup</n-button>
            </n-input-group>
        </n-modal>
        <n-modal
            preset="dialog"
            :show-icon="false"
            v-model:show="showOrgApiKeyModal">
            <n-card style="width: 600px" size="huge" title="Your Organization API Key (shown only once)" :bordered="false"
                role="dialog" aria-modal="true">

                <p>Please record these data as you will see API key only once (although you can re-generate it at any time):
                </p>
                <div><strong>API ID: </strong><n-input type="textarea" disabled v-model:value="apiKeyId" />
                </div>
                <div><strong>API Key: </strong><n-input type="textarea" disabled v-model:value="apiKey" />
                </div>
                <div><strong>Basic Authentication Header: </strong><n-input type="textarea" disabled
                        v-model:value="apiKeyHeader" rows="4" />
                </div>
            </n-card>
        </n-modal>
        <n-modal
            preset="dialog"
            :show-icon="false"
            v-model:show="showUserApiKeyModal" >
            <n-card style="width: 600px" size="huge" title="Your User API Key (shown only once)" :bordered="false"
                role="dialog" aria-modal="true">

                <p>Please record these data as you will see API key only once (although you can re-generate it at any time):
                </p>
                <div><strong>API ID: </strong><n-input type="textarea" disabled v-model:value="apiKeyId" />
                </div>
                <div><strong>API Key: </strong><n-input type="textarea" disabled v-model:value="apiKey" />
                </div>
                <div><strong>Basic Authentication Header: </strong><n-input type="textarea" disabled
                        v-model:value="apiKeyHeader" rows="5" />
                </div>
            </n-card>
        </n-modal>
    </div>
</template>
  
<script lang="ts" setup>
import { NSpace, NIcon, NCheckbox, NCheckboxGroup, NDropdown, NInput, NModal, NCard, NDataTable, NForm, NInputGroup, NButton, NFormItem, NSelect, NRadioGroup, NRadioButton, NTabs, NTabPane, NTooltip, NotificationType, useNotification, NFlex, NH5, NText, NGrid, NGi, DataTableColumns, NDynamicInput, NSwitch, NInputNumber, NAlert, NRadio, NDivider, NPopconfirm, NTag, NCollapse, NCollapseItem, NEmpty } from 'naive-ui'
import { useTabsActiveInView } from '@/utils/useTabsActiveInView'
import type { TabsScrollInst } from '@/utils/useTabsActiveInView'
import { vTabsA11y } from '@/utils/tabsA11y'
import { ComputedRef, h, ref, Ref, computed, onBeforeUnmount, onMounted, reactive, watch } from 'vue'
import type { SelectOption } from 'naive-ui'
import { useStore } from 'vuex'
import { useRoute, useRouter, RouterLink } from 'vue-router'
import { Edit as EditIcon, Trash, CirclePlus, Eye, QuestionMark, Search, FolderPlus, Package, Clipboard, User as UserIcon, Terminal2 as TerminalIcon, Shield as ShieldIcon, World as WorldIcon, Users as UsersIcon } from '@vicons/tabler'
import { Info20Regular, Power20Regular } from '@vicons/fluent'
import { Icon } from '@vicons/utils'
import commonFunctions from '@/utils/commonFunctions'
import { FDA_PROSE_FIELDS, FDA_PROSE_MAX_LENGTH, FDA_PROSE_TEA_NOTE, proseDiff, proseBaselineFrom, proseDirty, reseedProse } from '@/utils/fdaProseInput'
import { organizationToCommit, supportInjectionFromSettings } from '@/utils/orgSettingsCommit'
import { SSO_USERS_WITHOUT_ROLE_OPTIONS, SsoUsersWithoutRole, ssoUsersWithoutRoleInput, ssoUsersWithoutRoleOf } from '@/utils/licenseSeats'
import { addPerspectiveToComponent } from '@/utils/perspectiveMembership'
import { inviteFailureText } from '@/utils/inviteUser'
import { hiddenCharacterTextAnyLength, visibleAddress } from '@/utils/emailAddresses'
import { LISTED_COMPONENT_KINDS } from '@/utils/agentDocumentsView'
import Swal, { SweetAlertOptions } from 'sweetalert2'
import { Marked } from '@ts-stack/markdown'
import gql from 'graphql-tag'
import graphqlClient from '../utils/graphql'
import graphqlQueries from '../utils/graphqlQueries'
import { hardEndCell } from '@/utils/cliSessionLifetime'
import { DASHBOARD_VIEWS, DASHBOARD_VIEW_LABELS, DashboardView, dashboardViewToWire } from '@/utils/dashboardView'
import constants from '../utils/constants'
import { buildUserGroupUpdateInput } from '../utils/userGroupUpdateInput'
import { resolveApprovalRoles } from '../utils/approvalRoles'
import { InputTriggerEvent, OutputTriggerEvent } from '../utils/triggerTypes'
import { validateInputTrigger, validateOutputTrigger } from '../utils/triggerValidation'
import CelExpressionBuilder from './CelExpressionBuilder.vue'
import DownloadLogView from './DownloadLogView.vue'
import NotificationHistory from './NotificationHistory.vue'
import CreateApprovalPolicy from './CreateApprovalPolicy.vue'
import CreateApprovalEntry from './CreateApprovalEntry.vue'
import ScopedPermissions from './ScopedPermissions.vue'
import { boardNameOf, editorKeepsScope } from '@/utils/boardPermissions'
import ApiKeyPermissionsModal from './ApiKeyPermissionsModal.vue'
import ApiKeyDeclareModal from './ApiKeyDeclareModal.vue'
import { canDeclareKey, canReleaseKeyName, declaredSourceDetail, declaredSourceLabel, releasePayload, secretExpiresLabel } from '@/utils/apiKeyDeclaration'
import FederatedTrustRulesPanel from './FederatedTrustRulesPanel.vue'
import ExternalKeysPanel from './ExternalKeysPanel.vue'
import TeaCustomersPanel from './TeaCustomersPanel.vue'
import SbomSigningKeysPanel from './SbomSigningKeysPanel.vue'
import OrgDeclaredLicensePanel from './OrgDeclaredLicensePanel.vue'
import { UNSUPPORTED_NOTE } from '@/utils/declaredLicense'
import { UNSUPPORTED_TEXT } from '@/utils/sbomSigningKeys'
import { createApiKeyControls, apiKeyIdOf, apiKeyIdsColumn, apiKeyTypeColumn, apiKeyActivityColumns, apiKeyLeadColumns, apiKeyNotesColumn, apiKeySorters, escapeHtml, filterApiKeysBySearch } from '../utils/apiKeyControls'
import { uuidCopyColumn } from '../utils/uuidCopyColumn'
import { apiKeyPagination, byNewestKey, fmtKeyDate } from '@/utils/apiKeyTable'
import { normalizeSearchTerm } from '@/utils/tableSearch'
import { filterUsersBySearch } from '@/utils/orgUsersSearch'
import OrgIntegrations from './OrgIntegrations.vue'
import UpstreamSourcesPanel from './upstream/UpstreamSourcesPanel.vue'
import { upstreamSourcesAvailable } from '@/utils/upstream'
import OrgGlobalApprovalPolicyRules from './OrgGlobalApprovalPolicyRules.vue'
import ActionGuards from './ActionGuards.vue'
import TeaOrgPanel from './TeaOrgPanel.vue'
import SbomProfilesPanel from './SbomProfilesPanel.vue'
import SbomProfileOverrides from './SbomProfileOverrides.vue'
import PackageSettingsEditor from './PackageSettingsEditor.vue'
import SubmissionSecondConfirmerSetting from './SubmissionSecondConfirmerSetting.vue'
import FdaPremarketSwitchSetting from './FdaPremarketSwitchSetting.vue'
import RegistryHashSetting from './RegistryHashSetting.vue'
import OverlayRulesPanel from './OverlayRulesPanel.vue'
import { rulePrefillFromQuery } from '@/utils/supportGaps'
import { orgRulesWrite } from '@/utils/overlayRules'
import { useFdaPremarketSwitch } from '@/utils/fdaPremarketSwitch'
import { regulatoryPackagesAvailable } from '@/utils/packageSettings'
import { teaConfirmBeforeMembership, teaMembershipDelta, teaProfilesAvailable } from '@/utils/teaProfile'
import { loadTeaDocument } from '@/utils/teaDocuments'
import { outputEventTypeLabel, outputEventTypeOptionsForEdition, teaConfirmBeforeGlobalAutoPublish, TeaEditorView,
    teaOrgPublicBadgeTitle, teaOrgPublicSources, TeaOrgPublicSources, TeaProfileRow } from '@/utils/teaOutputEvents'
import TeaProfileEditor from './TeaProfileEditor.vue'
import IntegrityInbox from './IntegrityInbox.vue'
import AiModelCatalogueOfOrg from './AiModelCatalogueOfOrg.vue'
import TeamsOfOrg from './TeamsOfOrg.vue'
import ApiKeyGroupsOfOrg from './ApiKeyGroupsOfOrg.vue'
import ApiKeyGroupMembershipModal from './ApiKeyGroupMembershipModal.vue'
import AiAgentPoliciesOfOrg from './AiAgentPoliciesOfOrg.vue'
import CommittersOfOrg from './CommittersOfOrg.vue'
import { FetchPolicy } from '@apollo/client'
import {ApprovalEntry, ApprovalRole, ApprovalRequirement} from '@/utils/commonTypes'
import { idleCloseHoursOf, IDLE_CLOSE_HOURS_DEFAULT, IDLE_CLOSE_HOURS_MAX, IDLE_CLOSE_HOURS_MIN } from '@/utils/agentSessionIdle'
import { agentDisplayLabel } from '@/utils/agentSessionLabel'
import { apiKeyLabel, apiKeyLabelOf, cleanLabelText } from '@/utils/apiKeyLabel'
import { FREEFORM_CREATE_CONFIRM, keyCreatedFollowUp } from '@/utils/apiKeyCreated'
import { adminSubTabRequested, LABELING_TEXT_ANCHOR_ID, resolveOrgSettingsTab, SUBMISSION_TEXTS_HASH, type ProgrammaticSubTab } from '@/utils/orgSettingsTabs'
import { followAnchor } from '@/utils/anchorFollow'
import { loadApiKeyGroups } from '@/utils/apiKeyGroupsQuery'
import { apiKeyGroupsOfKey } from '@/utils/apiKeyGroupInput'
import { loadCombinedApiKeyOrgPermissions } from '@/utils/apiKeyGroupMembership'
import { combinedPermissionLines, sourcedPermissionLines, type PermissionNameResolvers } from '@/utils/combinedPermissionLines'
import { extractError } from '@/utils/notificationsCommon'

const route = useRoute()
const router = useRouter()
const store = useStore()
const notification = useNotification()

const notify = async function (type: NotificationType, title: string, content: string) {
    notification[type]({
        content: content,
        meta: title,
        duration: 3500,
        keepAliveOnHover: true
    })
}

onMounted(async () => {
    store.dispatch('fetchComponents', orgResolved.value)
    if (false && myUser.value.installationType !== 'OSS') initializeResourceGroup()
    isWritable.value = commonFunctions.isWritable(orgResolved.value, myUser.value, 'ORG')
    
    // Load data for the current tab (from URL or default) without router update
    const tabName = currentTab.value
    loadTabSpecificData(tabName)
})

async function loadTabSpecificData (tabName: string) {
    if (tabName === "integrations") {
        // OrgIntegrations loads its own data on mount; nothing to prefetch here.
    } else if (tabName === "users") {
        await Promise.all([
            loadUsers(),
            loadPerspectives(),
            loadBoardNames(),
            store.dispatch('fetchComponents', orgResolved.value),
            store.dispatch('fetchProducts', orgResolved.value),
            ...(myUser.value.installationType !== 'OSS' ? [store.dispatch('fetchInstances', orgResolved.value)] : [])
        ])
        loadInvitedUsers(true)
    } else if (tabName === "userGroups") {
        // Products as well as components: the team-assignment preview filters on
        // type, so a PRODUCT/ANY rule would otherwise preview "matches 0".
        store.dispatch('fetchProducts', orgResolved.value)
        await loadUsers() // Load users for the user selection dropdown
        if (myUser.value.installationType !== 'OSS') store.dispatch('fetchInstances', orgResolved.value)
        loadUserGroups()
    } else if (tabName === "programmaticAccess") {
        await loadUsers()
        if (myUser.value.installationType !== 'OSS') store.dispatch('fetchInstances', orgResolved.value)
        loadProgrammaticAccessKeys(true)
        loadApiKeyGroupsOfOrg()
        await Promise.all([
            loadPerspectives(),
            loadBoardNames(),
            store.dispatch('fetchProducts', orgResolved.value)
        ])
    } else if (tabName === "apiKeyGroups") {
        // the editor's pickers (ScopedPermissions) and the member picker (FREEFORM keys)
        await loadUsers()
        await Promise.all([
            loadPerspectives(),
            loadBoardNames(),
            store.dispatch('fetchComponents', orgResolved.value),
            store.dispatch('fetchProducts', orgResolved.value),
            ...(myUser.value.installationType !== 'OSS' ? [store.dispatch('fetchInstances', orgResolved.value)] : [])
        ])
        loadProgrammaticAccessKeys(true)
        loadApiKeyGroupsOfOrg()
    } else if (tabName === "customers") {
        // the customer editor's grant pickers only; the panel loads its own groups and keys
        await Promise.all([
            loadPerspectives(),
            store.dispatch('fetchComponents', orgResolved.value),
            store.dispatch('fetchProducts', orgResolved.value)
        ])
    } else if (tabName === "freeFormKeys") {
        // Same as programmaticAccess — formatValuesForApiKeys() resolves
        // the Updated By column against users.value, so the user list
        // must be loaded *before* the keys are formatted; otherwise
        // formatValuesForApiKeys is skipped (loadProgrammaticAccessKeys
        // only formats when both lists are non-empty) and the column
        // ends up blank for FREEFORM rows.
        await loadUsers()
        if (myUser.value.installationType !== 'OSS') store.dispatch('fetchInstances', orgResolved.value)
        loadProgrammaticAccessKeys(true)
        loadApiKeyGroupsOfOrg()
        await Promise.all([
            loadPerspectives(),
            loadBoardNames(),
            store.dispatch('fetchProducts', orgResolved.value)
        ])
    } else if (tabName === "policies") {
        fetchApprovalEntries()
        fetchApprovalPolicies()
        // Approval-policy global output events include EXTERNAL_VALIDATION
        // and INTEGRATION_TRIGGER types, both of which need ciIntegrations
        // populated to render their dropdowns. Without this load, the
        // form opens with empty integration selects.
        if (myUser.value.installationType !== 'OSS') loadCiIntegrations(true)
    } else if (tabName === "perspectives") {
        loadPerspectives()
    } else if (tabName === "adminSettings") {
        loadIgnoreViolation()
        loadOrgSettings()
        loadAdminSubTabData(adminSubTab.value)
    }
}

/** The data an Admin Settings sub-tab needs beyond what the tab itself loads. */
async function loadAdminSubTabData (subTab: string) {
    if (subTab === "sbomProfiles" || subTab === "regulatory" || subTab === "tea") {
        // The SBOM Profiles and Transparency Exchange API tables name their rows from the
        // perspectives list (Pro) and the products store, and the Regulatory editor names perspectives;
        // load both here so each sub-tab reads the same when it is opened directly. Components come
        // from onMounted.
        await Promise.all([
            ...(myUser.value.installationType !== 'OSS' ? [loadPerspectives()] : []),
            store.dispatch('fetchProducts', orgResolved.value)
        ])
    }
}

const showOrgApiKeyModal = ref(false)

const showOrgSettingsProgPermissionsModal = ref(false)

const showOrgSettingsUserPermissionsModal = ref(false)

const showKeyEditModal = ref(false)
const selectedEditKey = ref<any>({})
const programmaticSubTab = ref<ProgrammaticSubTab>('freeFormKeys')
// one search box per key sub-tab (the Free Form box filters its Key Requests table too); the terms stay in the page, never in the URL
const freeFormKeysSearch = ref('')
const userKeysSearch = ref('')
const scopedKeysSearch = ref('')
const shownKeyRequests = computed(() => filterApiKeysBySearch(computedKeyRequests.value, freeFormKeysSearch.value))
const shownFreeFormKeys = computed(() => filterApiKeysBySearch(computedFreeFormKeys.value, freeFormKeysSearch.value))
const shownUserKeys = computed(() => filterApiKeysBySearch(computedUserKeys.value, userKeysSearch.value))
const shownScopedKeys = computed(() => filterApiKeysBySearch(computedProgrammaticAccessKeys.value, scopedKeysSearch.value))
/** The empty-table text: names the term when one is set, naive-ui's "No Data" otherwise. */
function keysEmptyText (raw: string): string { const t = normalizeSearchTerm(raw); return t ? `No keys match "${t}"` : 'No Data' }
const federatedPanel = ref<any>(null)
function editRbacKey(row: any) {
    selectedEditKey.value = commonFunctions.deepCopy(row)
    showKeyEditModal.value = true
}
// ---- CLI sessions riding a key (admin view) ----
const showKeySessionsModal = ref(false)
const keySessionsKey = ref<any>(null)
const keySessions: Ref<any[]> = ref([])
async function showKeySessions (row: any) {
    keySessionsKey.value = row
    try {
        const resp: any = await graphqlClient.query({ query: gql`query cliSessionsOfKey($apiKeyUuid: ID!) { cliSessionsOfKey(apiKeyUuid: $apiKeyUuid) { uuid status user requestedFrom deviceInfo { reportedOs reportedTimeZone reportedClient observedIp } createdDate expiresDate hardExpiresDate lastUsedDate } }`, variables: { apiKeyUuid: row.uuid }, fetchPolicy: 'network-only' })
        keySessions.value = (resp.data.cliSessionsOfKey || []).map((s: any) => { const u = users.value.find((x: any) => x.uuid === s.user); return Object.assign({}, s, {
            userName: u ? (u.name || u.email) : (s.user || ''),
            createdDisplay: s.createdDate ? new Date(s.createdDate).toLocaleString('en-CA') : '',
            lastUsedDisplay: s.lastUsedDate ? new Date(s.lastUsedDate).toLocaleString('en-CA') : 'never',
            expiresDisplay: s.expiresDate ? new Date(s.expiresDate).toLocaleString('en-CA') : '',
            hardEndDisplay: hardEndCell(s.hardExpiresDate, (d: Date) => d.toLocaleString('en-CA')) }) })
        showKeySessionsModal.value = true
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
async function revokeKeySession (row: any) {
    const r = await Swal.fire({ title: 'Sign this CLI out?', text: `The session${row.requestedFrom ? ' on ' + row.requestedFrom : ''} stops working at once.`, icon: 'warning', showCancelButton: true, confirmButtonText: 'Revoke' })
    if (!r.value) return
    try {
        await graphqlClient.mutate({ mutation: gql`mutation revokeCliSession($uuid: ID!) { revokeCliSession(uuid: $uuid) }`, variables: { uuid: row.uuid }, fetchPolicy: 'no-cache' })
        notify('success', 'Revoked', 'CLI session revoked'); await showKeySessions(keySessionsKey.value); loadProgrammaticAccessKeys(false)
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
const keySessionFields: Ref<any> = ref([
    { key: 'userName', width: 220, title: 'User' },
    { key: 'requestedFrom', width: 180, title: 'CLI host (reported)' },
    { key: 'reportedOs', width: 150, title: 'System', render: (row: any) => h('span', { class: row.deviceInfo?.reportedOs ? '' : 'text-muted' }, row.deviceInfo?.reportedOs || 'unknown') },
    { key: 'reportedTimeZone', width: 130, title: 'Time zone', render: (row: any) => h('span', { class: row.deviceInfo?.reportedTimeZone ? '' : 'text-muted' }, row.deviceInfo?.reportedTimeZone || 'unknown') },
    { key: 'observedIp', width: 150, title: 'Address seen by server', render: (row: any) => h('code', { style: 'font-size: 12px;' }, row.deviceInfo?.observedIp || 'unknown') },
    { key: 'createdDisplay', width: 170, title: 'Signed in' },
    { key: 'lastUsedDisplay', width: 170, title: 'Last used' },
    { key: 'expiresDisplay', width: 170, title: 'Expires' },
    { key: 'hardEndDisplay', width: 170, title: 'Ends (key limit)' },
    { key: 'controls', title: 'Manage', render: (row: any) => h(NButton, { size: 'tiny', type: 'error', onClick: () => revokeKeySession(row) }, { default: () => 'Revoke' }) }
])

const showUserGroupPermissionsModal = ref(false)

function blurActiveElement() {
    if (document.activeElement instanceof HTMLElement) {
        document.activeElement.blur()
    }
}

async function handleUserPermissionsModalClose(show: boolean) {
    if (!show && userPermissionsDirty.value) {
        const confirmed = await commonFunctions.confirmUnsavedChanges()
        if (!confirmed) {
            showOrgSettingsUserPermissionsModal.value = true
            return
        }
    }
    showOrgSettingsUserPermissionsModal.value = show
}

async function handleUserGroupPermissionsModalClose(show: boolean) {
    if (!show && userGroupPermissionsDirty.value) {
        const confirmed = await commonFunctions.confirmUnsavedChanges()
        if (!confirmed) {
            showUserGroupPermissionsModal.value = true
            return
        }
    }
    showUserGroupPermissionsModal.value = show
}

const showUserApiKeyModal = ref(false)

const showOrgRegistryTokenModal = ref(false)

// Integration modal toggles, form state, and load helpers all moved to
// OrgIntegrations.vue.

const showComponentRegistryModal = ref(false)

const showCreateResourceGroupModal = ref(false)

const showCreateApprovalPolicy = ref(false)
const showCreateApprovalEntry = ref(false)
const showCreateApprovalRole = ref(false)
const showPopulateApprovalDefaultsModal = ref(false)
const populateApprovalDefaultsProcessing = ref(false)

const showCreatePerspectiveModal = ref(false)
const showEditPerspectiveModal = ref(false)
const showAddComponentToPerspectiveModal = ref(false)
const showAddProductToPerspectiveModal = ref(false)
const selectedComponentToAdd: Ref<string> = ref('')
const selectedProductToAdd: Ref<string> = ref('')

// Admin Settings - Ignore Violation Regexes
const ignoreViolation = reactive({
    licenseViolationRegexIgnore: [] as string[],
    securityViolationRegexIgnore: [] as string[],
    operationalViolationRegexIgnore: [] as string[]
})
const savingIgnoreViolation = ref(false)

// Admin Settings - Organization Settings
type SidPurlMode = 'DISABLED' | 'ENABLED_STRICT' | 'ENABLED_FLEXIBLE'

const orgSettings = reactive({
    justificationMandatory: false,
    reviewItemPriorityLevels: 3,
    agentSessionIdleCloseHours: IDLE_CLOSE_HOURS_DEFAULT,
    branchSuffixMode: 'APPEND' as 'APPEND' | 'NO_APPEND' | 'APPEND_EXCEPT_FOLLOW_VERSION',
    vexComplianceFramework: 'NONE' as 'NONE' | 'CISA',
    sidPurlMode: 'DISABLED' as SidPurlMode,
    // Authority segments are stored as a list of decoded strings ("Acme Robotics",
    // not "Acme%20Robotics"). The backend percent-encodes when emitting sid PURLs.
    sidAuthoritySegments: [] as string[],
    // FDA-Readiness-1 7f. Manufacturer-authored prose rendered into the generated
    // submission and labeling documents. Empty string here means "not authored yet";
    // it is never SENT as an empty string -- see the save handler.
    fdaAssessmentNarrative: '',
    fdaPatchesMayCeaseStatement: '',
    fdaRiskTransferProcessRef: '',
    fdaRiskIncreasesNotice: ''
})

const vexComplianceFrameworkOptions = [
    { label: 'None (CycloneDX baseline)', value: 'NONE' },
    { label: 'CISA VEX minimum requirements', value: 'CISA' }
]

const branchSuffixModeLabels: Record<string, string> = {
    APPEND: 'Append',
    NO_APPEND: 'Never Append',
    APPEND_EXCEPT_FOLLOW_VERSION: 'Append Except when Following Version'
}

const orgBranchSuffixModeOptions = [
    { label: branchSuffixModeLabels.APPEND, value: 'APPEND' },
    { label: branchSuffixModeLabels.NO_APPEND, value: 'NO_APPEND' },
    { label: branchSuffixModeLabels.APPEND_EXCEPT_FOLLOW_VERSION, value: 'APPEND_EXCEPT_FOLLOW_VERSION' }
]

const branchSuffixModeTooltip = [
    `${branchSuffixModeLabels.APPEND}: branches get a namespace suffix (e.g., 1.2.3-feat_login).`,
    `${branchSuffixModeLabels.NO_APPEND}: no branch suffix; on conflict the next version continues the component-wide sequence (0.1.0, 0.1.1 → 0.1.2); -0, -1, -2... only when no new version can be derived (e.g., pinned follow version).`,
    `${branchSuffixModeLabels.APPEND_EXCEPT_FOLLOW_VERSION}: append suffix unless the branch has a "follow version" dependency.`
].join('\n')

const sidPurlModeLabels: Record<SidPurlMode, string> = {
    DISABLED: 'Disabled',
    ENABLED_STRICT: 'Enabled — strict (org authority for every internal component)',
    ENABLED_FLEXIBLE: 'Enabled — flexible (components and perspectives may override)'
}

const sidPurlModeOptions = [
    { label: sidPurlModeLabels.DISABLED, value: 'DISABLED' },
    { label: sidPurlModeLabels.ENABLED_STRICT, value: 'ENABLED_STRICT' },
    { label: sidPurlModeLabels.ENABLED_FLEXIBLE, value: 'ENABLED_FLEXIBLE' }
]

const sidPurlModeTooltip = [
    'sid (Software IDentification) is a CPE-successor PURL type for vendor-asserted software identity.',
    '',
    'Disabled: no platform sid emission; tenant-supplied pkg:sid/... values pass through unchanged.',
    'Enabled — strict: every release of an INTERNAL component gets a sid PURL using the org authority. Component/perspective overrides not honored.',
    'Enabled — flexible: same default, but components and (SaaS) perspectives may override.',
    '',
    'Forward-only: pre-existing releases retain their identifiers unchanged. EXTERNAL components never receive a platform-stamped sid PURL.'
].join('\n')

const sidPurlAuthorityTooltip = [
    'Decoded authority segments — the platform encodes spaces and special characters at emission time.',
    '',
    'First segment is the authority:',
    '  - Domain form (contains a dot, e.g. "reliza.io"): self-asserted, no registration needed.',
    '  - Registry form (no dot, e.g. "myproject"): must be registered in the upstream PURL registry.',
    '',
    'Additional segments are publisher / business-unit / product-line context.',
    'Example: ["acme.com", "Acme Robotics"] -> pkg:sid/acme.com/Acme%20Robotics/<component>@<version>'
].join('\n')

const sidPurlOverrideOptions = [
    { label: 'Inherit from organization', value: 'INHERIT' },
    { label: 'Enable for this perspective', value: 'ENABLE' },
    { label: 'Disable for this perspective', value: 'DISABLE' }
]

const sidPurlIsEnabled = computed(() => orgSettings.sidPurlMode !== 'DISABLED')
const sidPurlSegmentsRequired = computed(() => orgSettings.sidPurlMode === 'ENABLED_STRICT')
const sidPurlAuthorityRegistryWarning = computed(() => {
    const first = orgSettings.sidAuthoritySegments[0]
    return !!first && !first.includes('.')
})

const savingOrgSettings = ref(false)

const myUser: ComputedRef<any> = computed((): any => store.getters.myuser)
const isGlobalAdmin = computed(() => myUser.value?.isGlobalAdmin === true)

const orgResolved: Ref<string> = ref('')
const myorg: ComputedRef<any> = computed((): any => store.getters.orgById(orgResolved.value))
if (route.params.orguuid) {
    orgResolved.value = route.params.orguuid.toString()
} else {
    orgResolved.value = myorg.value.uuid
}
// FDAW-61 (3.3, F-2): the SBOM Rules tab's organization write fact, over the refs as declared (orgRulesWrite unwraps).
const canWriteOrgRules: ComputedRef<boolean> = orgRulesWrite(myUser, orgResolved)
// FDAW-164: the FDA premarket (preview) switch; the package settings editors show only while it is offered.
const { fdaSwitch, apply: applyFdaSwitch } = useFdaPremarketSwitch(orgResolved,
    computed(() => myUser.value?.installationType))
const isOrgAdmin: ComputedRef<boolean> = computed((): any => {
    let isOrgAdmin = false
    if (myUser.value && myUser.value.permissions) {
        let orgPermission = myUser.value.permissions.permissions.find((p: any) => (p.org === orgResolved.value && p.object === orgResolved.value && p.scope === 'ORGANIZATION'))
        if (orgPermission && orgPermission.type === 'ADMIN') {
            isOrgAdmin = true
        }
    }
    return isOrgAdmin
})
const upstreamAvailable: ComputedRef<boolean> = computed((): boolean => upstreamSourcesAvailable(myUser.value?.installationType))

// Tab management with router integration
const defaultTab = isOrgAdmin.value ? 'integrations' : 'policies'
// Top-level tabs are role/edition gated in the template, so a deep-link or
// redirect can request a tab the current user can't see — leaving a blank
// n-tabs body. (The retired /notificationsOfOrg route now redirects to
// ?tab=integrations, and it was previously reachable by non-admin members.)
// Clamp an inaccessible requested tab back to the user's accessible default.
// Terminology, SBOM Profiles, Regulatory and Transparency Exchange API are sub-tabs of Admin Settings
// (?adminTab=), gated per sub-tab by isAdminSubTabAccessible below.
const adminOnlyTabs = ['integrations', 'audit', 'users', 'programmaticAccess', 'apiKeyGroups', 'freeFormKeys', 'adminSettings']
const proOnlyTabs = ['policies', 'committers', 'perspectives', 'upstreamSources']
function isTabAccessible (t: string): boolean {
    if (adminOnlyTabs.includes(t) && !isOrgAdmin.value) return false
    if (proOnlyTabs.includes(t) && myUser.value?.installationType === 'OSS') return false
    return true
}
const requestedTab = (route.query.tab as string) || defaultTab
const currentTab = ref(isTabAccessible(requestedTab) ? requestedTab : defaultTab)
// Free Form Keys and API Key Groups are Programmatic Access sub-tabs; an old link to either lands there.
const landing = resolveOrgSettingsTab(currentTab.value)
currentTab.value = landing.tab
if (landing.programmaticSubTab) programmaticSubTab.value = landing.programmaticSubTab
// API Key Groups loads its pickers and the groups when its sub-tab opens, as it did as a top-level tab. Set up after
// the landing above: a link to it already loads them through the Programmatic Access tab.
watch(programmaticSubTab, (sub) => { if (sub === 'apiKeyGroups') loadTabSpecificData('apiKeyGroups') })
watch(programmaticSubTab, (sub) => { if (sub === 'customers') loadTabSpecificData('customers') })
// Default Policies sub-tab is approvalPoliciesInner (Approval Policies) — the
// most common entry point. Approval Roles / Entries are configuration of
// vocabulary used inside the policies.
// Default sub-tabs, shared by the ref initializers and the query->tab sync
// watch below so the fallbacks stay in one place.
const DEFAULT_POLICY_SUBTAB = 'approvalPoliciesInner'
const DEFAULT_AUDIT_SUBTAB = 'downloadLog'
const DEFAULT_ADMIN_SUBTAB = 'general'
const policySubTab = ref(route.query.policyTab as string || DEFAULT_POLICY_SUBTAB)
// Audit sub-tab: Download Log + Delivery History, both on all editions.
const auditSubTab = ref(route.query.auditTab as string || DEFAULT_AUDIT_SUBTAB)
// Admin Settings sub-tab. SBOM Profiles and Transparency Exchange API show on every edition,
// Regulatory on Pro only; an unknown or hidden one falls back to General rather than a blank body.
const ADMIN_SUBTABS = ['general', 'terminology', 'sbomProfiles', 'regulatory', 'tea']
function isAdminSubTabAccessible (t: string): boolean {
    if (!ADMIN_SUBTABS.includes(t)) return false
    if (t === 'regulatory') return regulatoryPackagesAvailable(myUser.value?.installationType)
    if (t === 'sbomProfiles' || t === 'tea') return teaProfilesAvailable(myUser.value?.installationType)
    return true
}
// FDAW-174: an old ?adminTab=general#submission-labeling-text link asks for Regulatory, where the texts now
// are; accessibility is checked after the mapping, so where Regulatory is hidden it falls back to General.
function resolveAdminSubTab (t: string | undefined | null, hash?: string | null): string {
    const wanted = adminSubTabRequested(t, hash)
    return wanted && isAdminSubTabAccessible(wanted) ? wanted : DEFAULT_ADMIN_SUBTAB
}
const adminSubTab = ref(resolveAdminSubTab(route.query.adminTab as string, route.hash))

// Keep the tab selection in sync when the URL query changes while OrgSettings
// stays mounted -- e.g. an in-app "View delivery log" deep-link pushing
// ?tab=audit&auditTab=deliveryHistory from a child (channel card, subscription
// row). Fresh navigations pick these up at setup; this covers same-page pushes,
// which the setup-time reads would otherwise miss. Idempotent: each branch
// no-ops when the value is unchanged, so a user's own handleTabSwitch push
// doesn't double-load.
watch(() => [route.query.tab, route.query.auditTab, route.query.policyTab, route.query.adminTab], () => {
    // The admin sub-tab first: switching to Admin Settings loads the data of its sub-tab.
    const adt = resolveAdminSubTab(route.query.adminTab as string, route.hash)
    const adminSubTabChanged = adt !== adminSubTab.value
    if (adminSubTabChanged) adminSubTab.value = adt
    const requested = (route.query.tab as string) || defaultTab
    const resolved = resolveOrgSettingsTab(requested)
    const t = resolved.tab
    if (isTabAccessible(requested) && resolved.programmaticSubTab) programmaticSubTab.value = resolved.programmaticSubTab
    if (isTabAccessible(requested) && t !== currentTab.value) {
        currentTab.value = t
        loadTabSpecificData(t)
    } else if (adminSubTabChanged && currentTab.value === 'adminSettings') {
        loadAdminSubTabData(adt)
    }
    const at = (route.query.auditTab as string) || DEFAULT_AUDIT_SUBTAB
    if (at !== auditSubTab.value) auditSubTab.value = at
    const pt = (route.query.policyTab as string) || DEFAULT_POLICY_SUBTAB
    if (pt !== policySubTab.value) policySubTab.value = pt
})

// FDAW-409: the four strips keep a deep-linked or late tab in view once they have their final width (FDAW-362 round 3).
// A sub-strip's value source also reads currentTab, so it is armed again each time its pane is shown again.
const orgTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(orgTabsRef, currentTab)
const policyTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(policyTabsRef, () => [currentTab.value, policySubTab.value])
const programmaticTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(programmaticTabsRef, () => [currentTab.value, programmaticSubTab.value])
const adminTabsRef = ref<TabsScrollInst | null>(null)
useTabsActiveInView(adminTabsRef, () => [currentTab.value, adminSubTab.value])

const approvalRoleFields: any[] = [
    {
        key: 'id',
        title: 'Role ID'
    },
    {
        key: 'displayView',
        title: 'Display Name'
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 50,
        render: (row: any) => {
            let els: any[] = []
            if (isWritable.value) {
                const deleteEl = h(NPopconfirm, {
                    onPositiveClick: () => deleteApprovalRole(row.id)
                }, {
                    trigger: () => h(NIcon, {
                        title: 'Delete Approval Role',
                        class: 'icons clickable',
                        size: 20
                    }, { default: () => h(Trash) }),
                    default: () => `Delete approval role "${row.id}"? Components using this role will need an existing role re-assigned.`
                })
                els.push(deleteEl)
            }
            if (!els.length) els = [h('div'), row.status]
            return els
        }
    }
]

const apiKey: Ref<string> = ref('')
const apiKeyId: Ref<string> = ref('')
const apiKeyHeader: Ref<string> = ref('')

const newApprovalRole: Ref<any> = ref({
    id: '',
    displayView: ''
})

// Terminology settings
const DEFAULT_FEATURE_SET_LABEL = 'Feature Set'
const terminologyForm = ref({
    featureSetLabel: myorg.value?.terminology?.featureSetLabel || DEFAULT_FEATURE_SET_LABEL
})
const savingTerminology = ref(false)

async function saveTerminology() {
    savingTerminology.value = true
    try {
        const response: any = await graphqlClient.mutate({
            mutation: gql`
                mutation updateOrganizationTerminology($orgUuid: ID!, $terminology: TerminologyInput!) {
                    updateOrganizationTerminology(orgUuid: $orgUuid, terminology: $terminology) {
                        uuid
                        name
                        terminology {
                            featureSetLabel
                        }
                    }
                }
            `,
            variables: {
                orgUuid: orgResolved.value,
                terminology: {
                    featureSetLabel: terminologyForm.value.featureSetLabel || DEFAULT_FEATURE_SET_LABEL
                }
            },
            fetchPolicy: 'no-cache'
        })
        if (response.data?.updateOrganizationTerminology) {
            store.commit('UPDATE_ORGANIZATION', response.data.updateOrganizationTerminology)
            notify('success', 'Success', 'Terminology settings saved successfully')
        }
    } catch (err: any) {
        console.error('Error saving terminology:', err)
        notify('error', 'Error', 'Failed to save terminology settings')
    } finally {
        savingTerminology.value = false
    }
}

function resetTerminology() {
    terminologyForm.value.featureSetLabel = DEFAULT_FEATURE_SET_LABEL
    saveTerminology()
}

const botToken: Ref<string> = ref('')
const environmentTypes: Ref<string[]> = ref([])
const instancePermissions: Ref<any> = ref({})
const invitee = ref({
    org: orgResolved.value,
    email: '',
    type: ''
})

function resetInvitee () {
    invitee.value = {
        org: orgResolved.value,
        email: '',
        type: ''
    }
}
const myapp: Ref<any> = ref({})

const resourceGroups: ComputedRef<any> = computed((): any => store.getters.allResourceGroups)
const newappname: Ref<string> = ref('')
const permissionTypes: string[] = constants.PermissionTypes
const permissionTypeSelections: ComputedRef<any[]> = computed((): any => {

    if (permissionTypes.length) {
        let retSelection: any[] = []
        permissionTypes.forEach((el: string) => {
            const retObj = {
                label: commonFunctions.translatePermissionName(el),
                value: el
            }
            retSelection.push(retObj)
        })
        return retSelection
    } else {
        return []
    }
})
const permissionTypeswAdmin: string[] = constants.PermissionTypesWithAdmin


// ---- API key status and secrets (kill switch + AWS-style two-secret rotation): shared controls ----
const apiKeyControls = createApiKeyControls({ notify, reload: () => loadProgrammaticAccessKeys(false), canManage: () => isOrgAdmin.value, canMint: (row: any) => isOrgAdmin.value && !row.holder && row.type !== 'USER', isAdmin: () => isOrgAdmin.value, siblings: () => programmaticAccessKeys.value })
const apiKeyStatusColumn = { key: 'status', title: 'Status', width: 110, render: apiKeyControls.statusCell }
const apiKeySecretsColumn = { key: 'secrets', title: 'Secrets', width: 280, render: apiKeyControls.secretsCell }
// one client-side pager per key table, so each keeps its own page across reloads
const keyRequestsPagination = apiKeyPagination()
const freeFormKeysPagination = apiKeyPagination()
const userKeysPagination = apiKeyPagination()
const scopedKeysPagination = apiKeyPagination()

// ---- declared names (task RD3-11): the name an API_KEYS file knows a key by, and the apply that last wrote it ----
const showDeclareModal = ref(false)
const declareKey: Ref<any> = ref(null)
function openDeclareKey (row: any) {
    declareKey.value = row
    showDeclareModal.value = true
}
async function releaseKeyName (row: any) {
    try {
        await graphqlClient.mutate({ mutation: gql`mutation releaseApiKeyName($apiKeyUuid: ID!, $name: String) { declareApiKey(apiKeyUuid: $apiKeyUuid, name: $name) { uuid declaredName } }`, variables: releasePayload(row.uuid), fetchPolicy: 'no-cache' })
        notify('success', 'Released', `The name ${row.declaredName} was released`)
        await loadProgrammaticAccessKeys(false)
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
const apiKeyDeclaredColumn = {
    key: 'declaredName', width: 170, title: 'Declared As',
    sorter: apiKeySorters.declaredName,
    render: (row: any) => {
        const lines: any[] = [row.declaredName ? h('code', row.declaredName) : h('span', { class: 'text-muted' }, '—')]
        if (row.declarative) {
            lines.push(h('div', h(NTooltip, { trigger: 'hover' }, {
                trigger: () => h('span', { class: 'subtle' }, declaredSourceLabel(row.declarative)),
                default: () => 'Last written by an API_KEYS apply' + (declaredSourceDetail(row.declarative) ? ': ' + declaredSourceDetail(row.declarative) : '')
            })))
        }
        const life = secretExpiresLabel(row.secretExpiresDays)
        if (life) lines.push(h('div', { class: 'subtle' }, life))
        const actions: any[] = []
        if (canDeclareKey(row, isOrgAdmin.value)) {
            actions.push(h(NButton, { size: 'tiny', style: 'margin-right: 4px;', onClick: () => openDeclareKey(row) }, { default: () => row.declaredName ? 'Rename…' : 'Declare as…' }))
        }
        if (canReleaseKeyName(row, isOrgAdmin.value)) {
            actions.push(h(NPopconfirm, { positiveText: 'Release', negativeText: 'Cancel', onPositiveClick: () => releaseKeyName(row) }, {
                trigger: () => h(NButton, { size: 'tiny', type: 'warning' }, { default: () => 'Release name' }),
                default: () => `Release the name ${row.declaredName}? The next API_KEYS apply naming it creates a new key instead of updating this one.`
            }))
        }
        if (actions.length) lines.push(h('div', { style: 'display: flex; flex-wrap: wrap; align-items: center; row-gap: 3px; margin-top: 3px;' }, actions))
        return h('div', lines)
    }
}
/**
 * Key ids are created without a secret; minting the first one is its own step, offered right after creation,
 * except for a Free Form key, whose permissions are set first (keyCreatedFollowUp).
 */
async function createOrgKey (apiType: string, notes: string | null, label: string) {
    let created: any
    try {
        const resp: any = await graphqlClient.mutate({ mutation: gql`mutation createOrgApiKey($orgUuid: ID!, $apiType: ApiTypeEnum!, $notes: String) { createOrgApiKey(orgUuid: $orgUuid, apiType: $apiType, notes: $notes) { uuid } }`, variables: { orgUuid: orgResolved.value, apiType, notes }, fetchPolicy: 'no-cache' })
        created = resp.data.createOrgApiKey
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)); return }
    loadProgrammaticAccessKeys(false)
    const next = keyCreatedFollowUp(apiType, label)
    if (next.kind === 'notice') {
        notify('success', next.title, next.content)
        return
    }
    const r = await Swal.fire({ titleText: next.titleText, text: next.text, icon: 'success', showCancelButton: true,
        confirmButtonText: next.confirmButtonText, cancelButtonText: next.cancelButtonText })
    if (r.value) await apiKeyControls.mintSecret(created.uuid, 'Secret generated')
}

const programmaticAccessFields: Ref<any> = ref([
    ...apiKeyLeadColumns('scoped', () => programmaticAccessKeys.value, { testid: 'scopedKeys-key-uuid', notify }),
    ...apiKeyActivityColumns(),
    {
        key: 'object',
        width: 140,
        title: 'Object',
        sorter: apiKeySorters.object,
        render: (row: any) => {
            let el = h('span', row.object_val || '')
            if (row.type === 'COMPONENT') {
                el = h(
                    RouterLink,
                    {
                        to: {
                            name: 'ComponentsOfOrg',
                            params: {
                                orguuid: row.org,
                                compuuid: row.object
                            }
                        }
                    },
                    { default: () => row.object_val }
                )
            }
            return el
        }
    },
    {
        key: 'resolvedApprovals',
        width: 100,
        title: 'Approvals',
        render: (row: any) => {
            let el = h('div')
            if(row.type === 'REGISTRY_USER'){
                el = row.registryRobotLogin.includes('-private') ? h('div', 'Private') : h('div', 'Public')
            }else{
                let approval = resolveApprovals(row.permissions)
                el = h('div', approval)
            }
            return el
        }
    },
    apiKeyStatusColumn,
    apiKeySecretsColumn,
    apiKeyNotesColumn(120),
    {
        key: 'controls',
        title: 'Manage',
        render: (row: any) => {
            let el = h('div')
            let els: any[] = []
            if (isOrgAdmin.value) {
                if (row.type !== 'REGISTRY_USER' && myUser.value.installationType !== 'OSS') {
                    els.push(
                        h(
                            NIcon,
                            {
                                title: 'Set Approvals For Key',
                                class: 'icons clickable',
                                size: 25,
                                onClick: () => editKey(row.uuid)
                            }, { default: () => h(EditIcon) }
                        )
                    )
                }                    
                els.push(h(
                    NIcon,
                    {
                        title: 'Delete Key',
                        class: 'icons clickable',
                        size: 25,
                        onClick: () => deleteKey(row)
                    }, { default: () => h(Trash) }
                ))
            }
        
            el = h('div', els)
        
            return el

        }
    }
])
const freeFormKeyFields: Ref<any> = ref([
    ...apiKeyLeadColumns('freeForm', () => programmaticAccessKeys.value, { testid: 'freeFormKeys-key-uuid', notify }),
    ...apiKeyActivityColumns(),
    {
        key: 'holderName', width: 110, title: 'Holder',
        sorter: apiKeySorters.holder,
        render: (row: any) => {
            if (!row.holder) return h('span', { class: 'text-muted' }, '—')
            const kids: any[] = [h('span', row.holderName)]
            if (row.holderLeft) kids.push(h(NTag, { size: 'tiny', type: 'warning', style: 'margin-left: 6px;' }, { default: () => 'reassign' }))
            return h('div', kids)
        }
    },
    apiKeyStatusColumn,
    apiKeySecretsColumn,
    apiKeyNotesColumn(110),
    apiKeyDeclaredColumn,
    {
        key: 'apiKeyGroups', width: 160, title: 'Groups',
        render: (row: any) => {
            const names = apiKeyGroupsOfKey(apiKeyGroups.value, row.uuid).map(g => g.name)
            return names.length ? h('div', names.join(', ')) : h('span', { class: 'text-muted' }, '—')
        }
    },
    {
        key: 'boundAgents',
        width: 130,
        title: 'Bound Agent(s)',
        render: (row: any) => {
            const agents = row.boundAgents || []
            if (!agents.length) {
                return h('span', { class: 'text-muted' }, '—')
            }
            const links: any[] = []
            agents.forEach((a: any, idx: number) => {
                if (idx > 0) links.push(h('span', ', '))
                links.push(h(
                    RouterLink,
                    { to: { name: 'AiAgentView', params: { uuid: a.uuid } }, title: row.declaredName ? 'key: ' + cleanLabelText(row.declaredName) : undefined },
                    { default: () => agentDisplayLabel(a) }
                ))
            })
            return h('div', links)
        }
    },
    {
        key: 'controls',
        title: 'Manage',
        render: (row: any) => {
            const els: any[] = []
            if (isOrgAdmin.value) {
                els.push(
                    h(
                        NIcon,
                        {
                            title: 'Set Permissions For Key',
                            class: 'icons clickable',
                            size: 25,
                            onClick: () => editRbacKey(row)
                        }, { default: () => h(EditIcon) }
                    )
                )
                if (keyGroupOpsSupported.value === true && apiKeyGroupsSupported.value) {
                    els.push(h(NIcon, { title: 'API key groups of this key', class: 'icons clickable', size: 25, 'data-testid': 'key-groups-edit', onClick: () => openKeyGroups(row) }, { default: () => h(UsersIcon) }))
                    els.push(h(NTooltip, { trigger: 'hover', onUpdateShow: (shown: boolean) => { if (shown && !keyCombinedPermissions.value[row.uuid]) loadKeyCombinedPermissions(row) } }, {
                        trigger: () => h(NIcon, { title: 'View combined key permissions', class: 'icons clickable', size: 20, 'data-testid': 'key-permissions-eye' }, { default: () => h(Eye) }),
                        default: () => h('pre', { style: 'margin: 0; white-space: pre-wrap;' }, keyCombinedTooltipText(row))
                    }))
                }
                els.push(h(NIcon, { title: 'Holder (who mints the secrets)', class: 'icons clickable', size: 25, onClick: () => reassignHolder(row) }, { default: () => h(UserIcon) }))
                els.push(h(NIcon, { title: 'CLI sessions on this key', class: 'icons clickable', size: 25, onClick: () => showKeySessions(row) }, { default: () => h(TerminalIcon) }))
                els.push(h(
                    NIcon,
                    {
                        title: 'Delete Key',
                        class: 'icons clickable',
                        size: 25,
                        onClick: () => deleteKey(row)
                    }, { default: () => h(Trash) }
                ))
            }
            return h('div', els)
        }
    }
])
const userKeyFields: Ref<any> = ref([
    ...apiKeyLeadColumns('user', () => programmaticAccessKeys.value, { testid: 'userKeys-key-uuid', notify }),
    { key: 'ownerName', width: 140, title: 'Owner', sorter: apiKeySorters.owner },
    ...apiKeyActivityColumns(),
    apiKeyStatusColumn,
    apiKeySecretsColumn,
    {
        key: 'ceiling', width: 120, title: 'Ceiling',
        render: (row: any) => {
            const n = (row.permissions?.permissions || []).length
            return h('span', { class: n ? '' : 'text-muted' }, n ? `${n} permission${n === 1 ? '' : 's'}` : 'none (key is inert)')
        }
    },
    apiKeyNotesColumn(130),
    {
        key: 'controls', title: 'Manage',
        render: (row: any) => {
            const els: any[] = []
            if (isOrgAdmin.value) {
                els.push(h(NIcon, { title: 'Set Permission Ceiling For Key', class: 'icons clickable', size: 25, onClick: () => editRbacKey(row) }, { default: () => h(EditIcon) }))
                els.push(h(NIcon, { title: 'CLI sessions on this key', class: 'icons clickable', size: 25, onClick: () => showKeySessions(row) }, { default: () => h(TerminalIcon) }))
                els.push(h(NIcon, { title: 'Delete Key', class: 'icons clickable', size: 25, onClick: () => deleteKey(row) }, { default: () => h(Trash) }))
            }
            return h('div', els)
        }
    }
])
const programmaticAccessKeys: Ref<any[]> = ref([])
const registryHost: Ref<string> = ref('')
const robotName: Ref<string> = ref('')
const selectedKey: Ref<any> = ref({})
const selectedUser: Ref<any> = ref({})
const selectedUserType: Ref<string> = ref('')
// ciIntegrations stays here — the Policies tab's global-output-events
// selector (ciIntegrationsForGlobalSelect) still reads it.
const ciIntegrations: Ref<any[]> = ref([])


const users: Ref<any[]> = ref([])
async function loadUsers() {
    const fetchedUsers = await store.dispatch('fetchUsers', { orgUuid: orgResolved.value, includeInactive: true, includeCombinedPermissions: true })
    users.value = [...(fetchedUsers || [])].sort((a: any, b: any) =>
        (a.email || '').localeCompare((b.email || ''), undefined, { sensitivity: 'base' })
    )
    userEmailColumnReactive.sortOrder = 'ascend'
}

const activeUsers = computed(() => users.value.filter((u: any) => u.status !== 'INACTIVE'))
const inactiveUsers = computed(() => users.value.filter((u: any) => u.status === 'INACTIVE'))

const usersSearch = ref('')
const usersSearchTerm = computed(() => normalizeSearchTerm(usersSearch.value))
const shownActiveUsers = computed(() => filterUsersBySearch(activeUsers.value, usersSearch.value))
const shownInactiveUsers = computed(() => filterUsersBySearch(inactiveUsers.value, usersSearch.value))
const usersEmptyText = computed(() => usersSearchTerm.value ? `No users match "${usersSearch.value.trim()}"` : 'No Data')

const canInactivateUsers = computed(() => {
    return isGlobalAdmin.value || (isOrgAdmin.value && myorg.value?.type === 'DEFAULT')
})
// The user permissions modal: a Permissions tab, and a Danger zone tab holding Inactivate User,
// shown only when inactivating the selected user is an option (never for yourself).
const userModalTab = ref('permissions')
const showUserDangerZone = computed(() => canInactivateUsers.value && !!selectedUser.value?.uuid
    && selectedUser.value.uuid !== myUser.value?.uuid)

// User Groups
const showInactiveGroups = ref(false)
const userGroups: Ref<any[]> = ref([])

// API key groups (TPF-92 decision 1): one list for the API Key Groups tab, the Free Form Keys
// Groups column and the key modal's groups line; false once the server proves it has no groups.
const apiKeyGroups: Ref<any[]> = ref([])
const apiKeyGroupsSupported = ref(true)
async function loadApiKeyGroupsOfOrg () {
    keyCombinedPermissions.value = {}
    try {
        const r = await loadApiKeyGroups(graphqlClient, orgResolved.value, 'INTERNAL')
        apiKeyGroups.value = r.groups
        apiKeyGroupsSupported.value = r.supported
    } catch (error: any) {
        console.error('Error loading API key groups:', error)
        notify('error', 'Error', 'Failed to load API key groups: ' + extractError(error))
    }
}

// Key-side group operations (TPF-124): one probe per load decides whether the server has the key-side
// group operations (the combined-permissions query and the membership mutation); null = not probed yet, false = absent (both
// icons hidden), true = present. The per-key combined rows feed the eye tooltip and are cleared whenever
// the keys or the groups reload (either changes the rows).
const keyGroupOpsSupported = ref<boolean | null>(null)
let keyGroupOpsProbe: Promise<void> | null = null
const keyCombinedPermissions = ref<Record<string, { loading: boolean, rows: any[] | null, error?: string }>>({})
const showKeyGroupsModal = ref(false)
const keyGroupsKey = ref<any>(null)

function permissionNames (): PermissionNameResolvers {
    return {
        orgUuid: orgResolved.value,
        orgName: () => myorg.value?.name,
        perspectiveName: (uuid: string) => perspectives.value.find((persp: any) => persp.uuid === uuid)?.name,
        boardName: (uuid: string) => boardNameOf(orgBoards.value, uuid),
        component: (uuid: string) => store.getters.componentById(uuid)
    }
}

function probeKeyGroupOps (): Promise<void> {
    if (keyGroupOpsProbe) return keyGroupOpsProbe
    keyGroupOpsProbe = (async () => {
        if (keyGroupOpsSupported.value !== null || !isOrgAdmin.value) return
        const k = programmaticAccessKeys.value.find((x: any) => x.type === 'FREEFORM')
        if (!k) return
        try {
            const r = await loadCombinedApiKeyOrgPermissions(graphqlClient, orgResolved.value, k.uuid)
            keyGroupOpsSupported.value = r.supported
            if (r.supported) keyCombinedPermissions.value[k.uuid] = { loading: false, rows: r.rows }
        } catch (error: any) {
            console.error('Error probing key group operations:', error)
            notify('error', 'Error', 'Failed to read key permissions: ' + extractError(error))
        }
    })().finally(() => { keyGroupOpsProbe = null })
    return keyGroupOpsProbe
}

async function loadKeyCombinedPermissions (row: any) {
    keyCombinedPermissions.value[row.uuid] = { loading: true, rows: null }
    try {
        const r = await loadCombinedApiKeyOrgPermissions(graphqlClient, orgResolved.value, row.uuid)
        if (!r.supported) {
            keyGroupOpsSupported.value = false
            delete keyCombinedPermissions.value[row.uuid]
            return
        }
        keyCombinedPermissions.value[row.uuid] = { loading: false, rows: r.rows }
    } catch (error: any) {
        const message = extractError(error)
        keyCombinedPermissions.value[row.uuid] = { loading: false, rows: null, error: message }
        notify('error', 'Error', 'Failed to read key permissions: ' + message)
    }
}

function keyCombinedTooltipText (row: any): string {
    const st = keyCombinedPermissions.value[row.uuid]
    const header = `Combined Permissions for key ${keyLabelOf(row)}:\n\n`
    if (!st || st.loading) return header + 'loading...'
    if (st.error) return header + st.error
    if (st.rows && st.rows.length > 0) return header + sourcedPermissionLines(st.rows, permissionNames()).join('\n')
    return header + 'No permissions'
}

function openKeyGroups (row: any) {
    keyGroupsKey.value = row
    showKeyGroupsModal.value = true
}

function onKeyGroupsSaved () {
    loadApiKeyGroupsOfOrg()
}

const filteredUserGroups = computed(() => {
    const groups = showInactiveGroups.value
        ? userGroups.value
        : userGroups.value.filter((g: any) => g.status === 'ACTIVE')

    return [...groups].sort((a: any, b: any) =>
        (a.name || '').localeCompare((b.name || ''), undefined, { sensitivity: 'base' })
    )
})
const selectedUserGroup: Ref<any> = ref({})
const restoreMode = ref(false)

// Scoped permissions state (shared model for ScopedPermissions component)
const userScopedPermissions: Ref<any> = ref({
    orgPermission: { type: 'NONE', functions: [], approvals: [] },
    scopedPermissions: []
})
const userScopedPermissionsOriginal: Ref<any> = ref(null)
const userGroupScopedPermissions: Ref<any> = ref({
    orgPermission: { type: 'NONE', functions: [], approvals: [] },
    scopedPermissions: []
})
const userGroupScopedPermissionsOriginal: Ref<any> = ref(null)
const selectedUserGroupOriginal: Ref<any> = ref(null)

const userPermissionsDirty = computed(() => {
    if (!userScopedPermissionsOriginal.value) return false
    return commonFunctions.stableStringify(userScopedPermissions.value) !== commonFunctions.stableStringify(userScopedPermissionsOriginal.value)
})

// Projects the modal's editable state. Nothing here is per-modal editor state
// any more -- every key is a field of the group record itself.
function getUserGroupEditableState(group: any) {
    return {
        name: group?.name || '',
        description: group?.description || '',
        manualUsers: group?.manualUsers || [],
        connectedSsoGroups: group?.connectedSsoGroups || [],
    }
}

/**
 * Gates the modal's Save/Reset buttons and the close-confirmation prompt.
 *
 * <p>Deleted by accident in the Phase 2b cleanup: it sat immediately below
 * `teamMembersError`, and the regex removing that computed ran on past its
 * closing line and took this one too. Nothing caught it -- a template
 * reference to a missing setup binding is a RUNTIME ReferenceError, so the
 * build stays green, and every unit test here covers `utils/`, not components.
 * The symptom was that the edit-group modal could not be closed.
 */
const userGroupPermissionsDirty = computed(() => {
    const scopedDirty = userGroupScopedPermissionsOriginal.value
        ? commonFunctions.stableStringify(userGroupScopedPermissions.value) !== commonFunctions.stableStringify(userGroupScopedPermissionsOriginal.value)
        : false

    const detailsDirty = selectedUserGroupOriginal.value
        ? commonFunctions.stableStringify(getUserGroupEditableState(selectedUserGroup.value)) !== commonFunctions.stableStringify(selectedUserGroupOriginal.value)
        : false

    return scopedDirty || detailsDirty
})

const orgComponents = computed(() => store.getters.componentsOfOrg(orgResolved.value) || [])
// Names for the TEA profile rows of the organization: components and products.
const teaNamedObjects = computed(() => [...orgComponents.value, ...(store.getters.productsOfOrg(orgResolved.value) || [])])
const orgProducts = computed(() => store.getters.productsOfOrg(orgResolved.value) || [])
const allComponents = computed(() => [...orgComponents.value, ...orgProducts.value])

// Instance + cluster lists used by the ScopedPermissions component to
// expose per-instance and per-cluster permission sections (replaces
// the old UI's userInstancePermissionColumns / userClusterPermissionColumns
// data tables). Instances and clusters exist on every non-OSS installation;
// on OSS we short-circuit the lists to empty, which hides the corresponding
// sections everywhere ScopedPermissions is rendered
// (users, user groups, programmatic access, free-form keys).
const orgInstancesAndClusters = computed(() => {
    if (myUser.value?.installationType === 'OSS') return []
    const all = (store.getters.instancesOfOrg(orgResolved.value) || [])
    return all.filter((x: any) => x.revision === -1 && (x.status === 'ACTIVE' || !x.status))
})
const orgInstances = computed(() => orgInstancesAndClusters.value
    .filter((x: any) => x.instanceType === constants.InstanceType.STANDALONE_INSTANCE
        || x.instanceType === constants.InstanceType.CLUSTER_INSTANCE))
const orgClusters = computed(() => orgInstancesAndClusters.value
    .filter((x: any) => x.instanceType === constants.InstanceType.CLUSTER))
const newUserGroup: Ref<any> = ref({
    name: '',
    description: '',
    org: orgResolved.value
})

function resetNewUserGroup() {
    newUserGroup.value = {
        name: '',
        description: '',
        org: orgResolved.value
    }
}

async function loadUserGroups() {
    try {
        const response = await graphqlClient.query({
            query: gql`
                query getUserGroups($org: ID!) {
                    getUserGroups(org: $org) {
                        uuid
                        name
                        description
                        status
                        users
                        manualUsers
                        userDetails {
                            uuid
                            name
                            email
                        }
                        manualUserDetails {
                            uuid
                            name
                            email
                        }
                        permissions {
                            permissions {
                                org
                                scope
                                object
                                type
                                meta
                                approvals
                                functions
                            }
                        }
                        connectedSsoGroups
                        createdDate
                        lastUpdatedBy
                    }
                }`,
            variables: {
                org: orgResolved.value
            },
            fetchPolicy: 'no-cache'
        })
        userGroups.value = response.data.getUserGroups || []
    } catch (error: any) {
        console.error('Error loading user groups:', error)
        notify('error', 'Error', 'Failed to load user groups')
    }
}


function userGroupRowClassName(row: any) {
    return row.status === 'INACTIVE' ? 'inactive-row' : ''
}

// Perspectives
const perspectives: Ref<any[]> = ref([])
// The org's boards ({ uuid, name }) for the Per-Board section and for naming BOARD grants (task 428b4a71).
const orgBoards: Ref<any[]> = ref([])
async function loadBoardNames () {
    try {
        orgBoards.value = await store.dispatch('fetchAgentBoardNamesOfOrg', orgResolved.value) ?? []
    } catch (e) {
        console.warn('permissions editor: the org\'s boards are unavailable to this user', e)
        orgBoards.value = []
    }
}
const newPerspective: Ref<any> = ref({
    name: ''
})
const showPerspectiveComponentsModal = ref(false)
const showPerspectiveGuardsModal: Ref<boolean> = ref(false)
const showPerspectiveTeaModal: Ref<boolean> = ref(false)
// The perspective TEA dialog's editors (TEA-30): an override change reloads their SBOM profile catalogs only.
const perspectiveTeaEditor = ref<any>(null)
const perspectivePackageEditor = ref<any>(null)
function reloadPerspectiveSbomConsumers () {
    perspectiveTeaEditor.value?.reloadCatalog()
    perspectivePackageEditor.value?.reloadCatalog()
}
const perspectiveNamesMap = computed((): Record<string, string> => {
    const out: Record<string, string> = {}
    for (const p of perspectives.value) if (p?.uuid) out[p.uuid] = p.name
    return out
})
const selectedPerspectiveUuid: Ref<string> = ref('')
const selectedPerspectiveName: Ref<string> = ref('')
const selectedPerspectiveType: Ref<string> = ref('')
const perspectiveComponents: Ref<any[]> = ref([])
const editingPerspective: Ref<any> = ref({
    uuid: '',
    name: '',
    type: 'PERSPECTIVE',
    sidPurlOverride: 'INHERIT',
    sidAuthoritySegments: [] as string[]
})

// Read the live org mode from the store so this section works regardless of whether
// the Admin Settings tab has been visited (which is what populates the orgSettings form state).
const orgSidPurlMode = computed((): string => myorg.value?.settings?.sidPurlMode || 'DISABLED')

// Product-derived perspectives never carry sid override fields. This locks the entire section.
const isProductDerivedPerspective = computed((): boolean => editingPerspective.value.type !== 'PERSPECTIVE')

// Override select is also locked when the org isn't ENABLED_FLEXIBLE (overrides not honored).
// Authority segments stay editable regardless — segments are data, not policy, and admins
// can pre-stage them ahead of a future mode flip.
const perspectiveSidOverrideLocked = computed((): boolean => {
    return isProductDerivedPerspective.value || orgSidPurlMode.value !== 'ENABLED_FLEXIBLE'
})

const perspectiveSidOverrideLockedReason = computed((): string => {
    if (isProductDerivedPerspective.value) {
        return 'sid override is only configurable on real perspectives. Product-derived perspectives never carry sid override fields.'
    }
    if (orgSidPurlMode.value === 'DISABLED') {
        return 'Override locked because the organization has sid PURL turned off. Authority segments below are still editable; the override only takes effect once sid is enabled.'
    }
    if (orgSidPurlMode.value === 'ENABLED_STRICT') {
        return 'Override locked because the organization is in "Enabled — strict" mode (no per-perspective overrides). Switch to "Enabled — flexible" in Admin Settings to enable overrides.'
    }
    return ''
})

const savingPerspectiveSid = ref(false)

const perspectiveComponentColumns = [
    {
        key: 'name',
        title: 'Name',
        render(row: any) {
            return h(
                RouterLink,
                {
                    to: { name: 'ComponentsOfOrg', params: { orguuid: row.org, compuuid: row.uuid } }
                },
                () => row.name
            )
        }
    },
    {
        key: 'type',
        title: 'Type',
        render(row: any) {
            return h('div', row.type === 'COMPONENT' ? 'Component' : 'Product')
        }
    },
    {
        key: 'source',
        title: () => {
            return h('div', { style: 'display: flex; align-items: center; gap: 4px;' }, [
                h('span', 'Source'),
                h(
                    NTooltip,
                    {},
                    {
                        trigger: () => h(
                            NIcon,
                            {
                                size: 16,
                                style: 'cursor: help;'
                            },
                            () => h(QuestionMark)
                        ),
                        default: () => 'Manual: Component was added manually to this perspective. Transitive: Component was added as a transitive dependency of a product.'
                    }
                )
            ])
        },
        render(row: any) {
            const isManual = row.perspectiveDetails?.some((pd: any) => pd.uuid === selectedPerspectiveUuid.value)
            return h('div', isManual ? 'Manual' : 'Transitive')
        }
    }
]

const perspectiveUuidColumn = uuidCopyColumn({ what: 'Perspective UUID', testid: 'perspective-uuid', notify })

const perspectiveFields = [
    {
        key: 'name',
        title: 'Perspective Name'
    },
    perspectiveUuidColumn,
    {
        key: 'createdDate',
        title: 'Created Date',
        render(row: any) {
            return h('div', row.createdDate ? new Date(row.createdDate).toLocaleString() : '')
        }
    },
    {
        key: 'source',
        title: () => {
            return h('div', { style: 'display: flex; align-items: center; gap: 4px;' }, [
                h('span', 'Source'),
                h(
                    NTooltip,
                    {},
                    {
                        trigger: () => h(
                            NIcon,
                            {
                                size: 16,
                                style: 'cursor: help;'
                            },
                            () => h(QuestionMark)
                        ),
                        default: () => 'Auto perspectives are created automatically per each Product. They cannot be edited.'
                    }
                )
            ])
        },
        render(row: any) {
            return h('div', row.type === 'PERSPECTIVE' ? 'Manual' : 'Auto')
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 50,
        render(row: any) {
            const actions = [
                h(
                    NIcon,
                    {
                        title: 'View Connected Components',
                        class: 'icons clickable',
                        size: 25,
                        onClick: () => showPerspectiveComponentsModalFn(row.uuid, row.name, row.type)
                    },
                    () => h(Eye)
                )
            ]

            // The TEA profile of every row: a real perspective's own, a product's as its
            // COMPONENT-scope profile (TEA-2).
            actions.push(
                h(
                    NIcon,
                    {
                        title: 'TEA profile',
                        class: 'icons clickable',
                        size: 25,
                        'data-testid': 'perspective-tea-action',
                        onClick: () => showPerspectiveTeaModalFn(row.uuid, row.name, row.type)
                    },
                    () => h(WorldIcon)
                )
            )

            // Guards are readable on every real perspective; product-derived ones are not
            // editable at all, so they carry none.
            if (row.type !== 'PRODUCT') {
                actions.push(
                    h(
                        NIcon,
                        {
                            title: 'Action Guards',
                            class: 'icons clickable',
                            size: 25,
                            onClick: () => showPerspectiveGuardsModalFn(row.uuid, row.name)
                        },
                        () => h(ShieldIcon)
                    )
                )
            }
            
            // Add edit and delete icons only for admin users AND if not PRODUCT type
            if (isOrgAdmin.value && row.type !== 'PRODUCT') {
                actions.push(
                    h(
                        NIcon,
                        {
                            title: 'Edit Perspective',
                            class: 'icons clickable',
                            size: 25,
                            onClick: () => editPerspective(row)
                        },
                        () => h(EditIcon)
                    )
                )
                actions.push(
                    h(
                        NIcon,
                        {
                            title: 'Delete Perspective',
                            class: 'icons clickable',
                            size: 25,
                            style: 'color: #d03050;',
                            onClick: () => deletePerspective(row)
                        },
                        () => h(Trash)
                    )
                )
            }
            
            return h('div', actions)
        }
    }
]

async function loadPerspectives() {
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
                        sidPurlOverride
                        sidAuthoritySegments
                    }
                }`,
            variables: {
                org: orgResolved.value
            },
            fetchPolicy: 'no-cache'
        })
        perspectives.value = response.data.perspectives || []
    } catch (error: any) {
        console.error('Error loading perspectives:', error)
        notify('error', 'Error', 'Failed to load perspectives')
    }
}

async function createPerspective() {
    if (!newPerspective.value.name || !newPerspective.value.name.trim()) {
        notify('error', 'Error', 'Perspective name is required')
        return
    }
    
    processingMode.value = true
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation createPerspective($org: ID!, $name: String!) {
                    createPerspective(org: $org, name: $name) {
                        uuid
                        name
                        org
                        createdDate
                    }
                }`,
            variables: {
                org: orgResolved.value,
                name: newPerspective.value.name.trim()
            }
        })
        
        if (response.data && response.data.createPerspective) {
            perspectives.value.push(response.data.createPerspective)
            notify('success', 'Success', 'Perspective created successfully')
            resetCreatePerspective()
        }
    } catch (error: any) {
        console.error('Error creating perspective:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.toString()))
    } finally {
        processingMode.value = false
    }
}

function resetCreatePerspective() {
    newPerspective.value = {
        name: ''
    }
    showCreatePerspectiveModal.value = false
}

function showPerspectiveTeaModalFn(perspectiveUuid: string, perspectiveName: string, perspectiveType: string) {
    selectedPerspectiveUuid.value = perspectiveUuid
    selectedPerspectiveName.value = perspectiveName
    selectedPerspectiveType.value = perspectiveType
    showPerspectiveTeaModal.value = true
}

function showPerspectiveGuardsModalFn(perspectiveUuid: string, perspectiveName: string) {
    selectedPerspectiveUuid.value = perspectiveUuid
    selectedPerspectiveName.value = perspectiveName
    showPerspectiveGuardsModal.value = true
}

async function showPerspectiveComponentsModalFn(perspectiveUuid: string, perspectiveName: string, perspectiveType: string = 'PERSPECTIVE') {
    selectedPerspectiveUuid.value = perspectiveUuid
    selectedPerspectiveName.value = perspectiveName
    selectedPerspectiveType.value = perspectiveType
    showPerspectiveComponentsModal.value = true
    
    // Load components and products for the org
    await store.dispatch('fetchComponents', orgResolved.value)
    await store.dispatch('fetchProducts', orgResolved.value)
    
    try {
        const response = await graphqlClient.query({
            query: gql`
                query componentsOfPerspective($perspectiveUuid: ID!, $kinds: [ComponentKind]) {
                    componentsOfPerspective(perspectiveUuid: $perspectiveUuid, kinds: $kinds) {
                        uuid
                        name
                        org
                        type
                        perspectiveDetails {
                            uuid
                        }
                    }
                }`,
            variables: {
                perspectiveUuid: perspectiveUuid,
                // The kinds the available list (the store's component list) holds, so that a member is never offered as available.
                kinds: LISTED_COMPONENT_KINDS
            },
            fetchPolicy: 'no-cache'
        })
        const components = response.data.componentsOfPerspective || []
        perspectiveComponents.value = components.sort((a: any, b: any) => {
            // 1. Sort by Type (Product before Component)
            if (a.type !== b.type) {
                // If a is PRODUCT, it comes first (-1). If a is COMPONENT (and b is PRODUCT), a comes second (1).
                return a.type === 'PRODUCT' ? -1 : 1
            }
            
            // 2. Sort by Source (Manual before Transitive)
            const aManual = a.perspectiveDetails?.some((pd: any) => pd.uuid === perspectiveUuid)
            const bManual = b.perspectiveDetails?.some((pd: any) => pd.uuid === perspectiveUuid)
            
            if (aManual !== bManual) {
                // If a is Manual (true), it comes first (-1). If a is Transitive (false), it comes second (1).
                return aManual ? -1 : 1
            }
            
            // 3. Optional: Sort by Name alphabetically as a tie-breaker
            return (a.name || '').localeCompare(b.name || '')
        })
    } catch (error: any) {
        console.error('Error loading perspective components:', error)
        notify('error', 'Error', 'Failed to load components for this perspective')
        perspectiveComponents.value = []
    }
}

const availableComponentsOptions: ComputedRef<SelectOption[]> = computed(() => {
    const allComponents = store.getters.componentsOfOrg(orgResolved.value)
    const perspectiveComponentUuids = perspectiveComponents.value.map(c => c.uuid)
    return allComponents
        .filter((c: any) => !perspectiveComponentUuids.includes(c.uuid))
        .map((c: any) => ({
            label: c.name,
            value: c.uuid
        }))
})

const availableProductsOptions: ComputedRef<SelectOption[]> = computed(() => {
    const allProducts = store.getters.productsOfOrg(orgResolved.value)
    const perspectiveComponentUuids = perspectiveComponents.value.map(c => c.uuid)
    return allProducts
        .filter((p: any) => !perspectiveComponentUuids.includes(p.uuid))
        .map((p: any) => ({
            label: p.name,
            value: p.uuid
        }))
})

// TEA-9's PUBLIC confirmation on main's one-membership add (TEA-16): the dry-run asks about the list
// the add produces, the component's stored perspectives plus the one being added, which is the list
// the server gate evaluates. The stored perspectives are read here: the dialog fills the store with
// ComponentShortData, which carries none. true when the add may go ahead.
async function confirmTeaMembershipAdd (componentUuid: string, scopeWord: 'component' | 'product'): Promise<boolean> {
    if (!teaProfilesAvailable(myUser.value.installationType)) return true
    const storedResp: any = await graphqlClient.query({
        query: graphqlQueries.TeaComponentPerspectivesGql,
        variables: { componentUuid },
        fetchPolicy: 'no-cache'
    })
    const current: any[] = storedResp.data.component?.perspectiveDetails ?? []
    const afterAdd: string[] = [...current.map((p: any) => p.uuid).filter((u: string) => u !== selectedPerspectiveUuid.value), selectedPerspectiveUuid.value]
    const exposureResp: any = await loadTeaDocument(graphqlClient, {
        query: graphqlQueries.TeaMembershipExposureChangeGql,
        variables: { componentUuid, perspectiveUuids: afterAdd },
        fetchPolicy: 'no-cache'
    })
    const delta = teaMembershipDelta(afterAdd, current, perspectives.value)
    const confirm = teaConfirmBeforeMembership(exposureResp.data.teaMembershipExposureChange, delta.added, delta.removed, delta.names, scopeWord)
    if (!confirm) return true
    const answer: any = await Swal.fire({ ...confirm, icon: 'warning', showCancelButton: true, cancelButtonText: 'Cancel' })
    return !!answer?.isConfirmed
}

async function addComponentToPerspective() {
    if (!selectedComponentToAdd.value) {
        notify('error', 'Error', 'Please select a component')
        return
    }
    
    processingMode.value = true
    try {
        if (!(await confirmTeaMembershipAdd(selectedComponentToAdd.value, 'component'))) return
        const added = await addPerspectiveToComponent(graphqlClient, selectedComponentToAdd.value, selectedPerspectiveUuid.value)
        
        if (added) {
            notify('success', 'Success', 'Component added to perspective successfully')
            showAddComponentToPerspectiveModal.value = false
            selectedComponentToAdd.value = ''
            // Reload perspective components
            await showPerspectiveComponentsModalFn(selectedPerspectiveUuid.value, selectedPerspectiveName.value, selectedPerspectiveType.value)
        }
    } catch (error: any) {
        console.error('Error adding component to perspective:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.toString()))
    } finally {
        processingMode.value = false
    }
}

async function addProductToPerspective() {
    if (!selectedProductToAdd.value) {
        notify('error', 'Error', 'Please select a product')
        return
    }
    
    processingMode.value = true
    try {
        if (!(await confirmTeaMembershipAdd(selectedProductToAdd.value, 'product'))) return
        const added = await addPerspectiveToComponent(graphqlClient, selectedProductToAdd.value, selectedPerspectiveUuid.value)
        
        if (added) {
            notify('success', 'Success', 'Product added to perspective successfully')
            showAddProductToPerspectiveModal.value = false
            selectedProductToAdd.value = ''
            // Reload perspective components
            await showPerspectiveComponentsModalFn(selectedPerspectiveUuid.value, selectedPerspectiveName.value, selectedPerspectiveType.value)
        }
    } catch (error: any) {
        console.error('Error adding product to perspective:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.toString()))
    } finally {
        processingMode.value = false
    }
}

function editPerspective(perspective: any) {
    editingPerspective.value = {
        uuid: perspective.uuid,
        name: perspective.name,
        type: perspective.type || 'PERSPECTIVE',
        sidPurlOverride: perspective.sidPurlOverride || 'INHERIT',
        sidAuthoritySegments: Array.isArray(perspective.sidAuthoritySegments)
            ? [...perspective.sidAuthoritySegments]
            : []
    }
    showEditPerspectiveModal.value = true
}

async function savePerspectiveSid() {
    if (isProductDerivedPerspective.value) {
        return
    }
    savingPerspectiveSid.value = true
    try {
        const trimmedSegments = (editingPerspective.value.sidAuthoritySegments || [])
            .map((s: string) => (s ?? '').trim())
            .filter((s: string) => s.length > 0)
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation updatePerspectiveSidPurl($uuid: ID!, $override: SidPurlOverride, $segments: [String!]) {
                    updatePerspectiveSidPurl(uuid: $uuid, sidPurlOverride: $override, sidAuthoritySegments: $segments) {
                        uuid
                        name
                        type
                        sidPurlOverride
                        sidAuthoritySegments
                    }
                }`,
            variables: {
                uuid: editingPerspective.value.uuid,
                // Always send override as a concrete value (INHERIT clears the server-side store).
                override: editingPerspective.value.sidPurlOverride || 'INHERIT',
                segments: trimmedSegments
            },
            fetchPolicy: 'no-cache'
        })
        const updated = (response.data as any)?.updatePerspectiveSidPurl
        if (updated) {
            const index = perspectives.value.findIndex(p => p.uuid === editingPerspective.value.uuid)
            if (index !== -1) {
                perspectives.value[index] = { ...perspectives.value[index], ...updated }
            }
            // Sync local form with server-canonicalized values.
            editingPerspective.value.sidPurlOverride = updated.sidPurlOverride || 'INHERIT'
            editingPerspective.value.sidAuthoritySegments = updated.sidAuthoritySegments || []
            notify('success', 'Saved', 'Perspective sid override updated.')
        }
    } catch (error: any) {
        notify('error', 'Save Failed', commonFunctions.extractGraphQLErrorMessage(error))
    } finally {
        savingPerspectiveSid.value = false
    }
}

async function updatePerspectiveName() {
    if (!editingPerspective.value.name || !editingPerspective.value.name.trim()) {
        notify('error', 'Error', 'Perspective name is required')
        return
    }
    
    processingMode.value = true
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation updatePerspective($uuid: ID!, $name: String!) {
                    updatePerspective(uuid: $uuid, name: $name) {
                        uuid
                        name
                        org
                        createdDate
                    }
                }`,
            variables: {
                uuid: editingPerspective.value.uuid,
                name: editingPerspective.value.name.trim()
            }
        })
        
        if (response.data && response.data.updatePerspective) {
            // Spread so type / sidPurlOverride / sidAuthoritySegments survive — the rename
            // mutation only returns name/uuid/org/createdDate, but the local list row
            // carries fields the table + edit modal both depend on.
            const index = perspectives.value.findIndex(p => p.uuid === editingPerspective.value.uuid)
            if (index !== -1) {
                perspectives.value[index] = { ...perspectives.value[index], ...response.data.updatePerspective }
            }
            notify('success', 'Success', 'Perspective updated successfully')
            // Don't auto-close: user may still want to save sid override changes from the same modal.
        }
    } catch (error: any) {
        console.error('Error updating perspective:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.toString()))
    } finally {
        processingMode.value = false
    }
}

function cancelEditPerspective() {
    editingPerspective.value = {
        uuid: '',
        name: '',
        type: 'PERSPECTIVE',
        sidPurlOverride: 'INHERIT',
        sidAuthoritySegments: [] as string[]
    }
    showEditPerspectiveModal.value = false
}

async function deletePerspective(perspective: any) {
    const swalResult = await Swal.fire({
        titleText: `Are you sure you want to archive perspective "${perspective.name}"?`,
        text: 'If you proceed, the perspective will be archived.',
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, archive!',
        cancelButtonText: 'No, cancel'
    })

    if (swalResult.value) {
        try {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation deletePerspective($uuid: ID!) {
                        deletePerspective(uuid: $uuid) {
                            uuid
                            name
                        }
                    }`,
                variables: {
                    uuid: perspective.uuid
                }
            })
            
            if (response.data && response.data.deletePerspective) {
                // Remove the perspective from the list
                const index = perspectives.value.findIndex(p => p.uuid === perspective.uuid)
                if (index !== -1) {
                    perspectives.value.splice(index, 1)
                }
                notify('success', 'Archived!', `Perspective "${perspective.name}" has been archived successfully.`)
            }
        } catch (error: any) {
            Swal.fire({ titleText: 'Error!', text: commonFunctions.parseGraphQLError(error.message), icon: 'error' })
        }
    } else if (swalResult.dismiss === Swal.DismissReason.cancel) {
        notify('info', 'Cancelled', 'Archiving perspective cancelled.')
    }
}


const userEmailColumn = 
    {
        key: 'email',
        title: 'Email',
        sortOrder: '',
        render: (row: any) => visibleAddress(row.email)
    }
const userEmailColumnReactive = reactive(userEmailColumn)

const userUuidColumn = uuidCopyColumn({ what: 'User UUID', testid: 'user-uuid', notify })
const userFields = [
    userEmailColumn,
    {
        key: 'name',
        title: 'Name'
    },
    userUuidColumn,
    {
        key: 'permission',
        title: 'Permissions',
        render(row: any) {
            const combinedPerms = row.combinedUserOrgPermissions?.permissions || []
            const orgPermission = combinedPerms.find((p: any) => p.scope === 'ORGANIZATION' && p.object === orgResolved.value)
            const permissionText = orgPermission ? commonFunctions.translatePermissionName(orgPermission.type) : extractOrgWidePermission(row)
            
            const permissionLines = combinedPerms.length > 0
                ? combinedPermissionLines(combinedPerms, permissionNames()).join('\n')
                : 'No combined permissions'
            
            const tooltipContent = `Combined Permissions for the User ${visibleAddress(row.email)}:\n\n${permissionLines}`
            
            return h('div', { style: 'display: flex; align-items: center; gap: 8px;' }, [
                h('span', permissionText),
                isOrgAdmin.value ? h(
                    NTooltip,
                    { trigger: 'hover' },
                    {
                        trigger: () => h(
                            NIcon,
                            {
                                title: 'View combined user permissions',
                                class: 'icons clickable',
                                size: 20
                            },
                            { default: () => h(Eye) }
                        ),
                        default: () => h('pre', { style: 'margin: 0; white-space: pre-wrap;' }, tooltipContent)
                    }
                ) : null
            ])
        }
    },
    {
        key: 'controls',
        title: 'Manage',
        render(row: any) {
            let el = h('div')
            let els: any[] = []
            // Your own row has no controls: you can neither edit your own permissions nor remove yourself.
            if (isOrgAdmin.value && row.uuid !== myUser.value.uuid) {
                els = [
                    h(
                        NIcon,
                        {
                            title: 'Modify user permissions',
                            class: 'icons clickable',
                            size: 25,
                            onClick: () => editUser(row.email)
                        }, { default: () => h(EditIcon) }
                    ),
                    h(
                        NIcon,
                        {
                            title: 'Remove User From Organization',
                            class: 'icons clickable',
                            size: 25,
                            onClick: () => removeUser(row.uuid)
                        }, { default: () => h(Trash) }
                    )
                ]
            }
            el = h('div', els)
        
            return el
        }
    }
]
const inactiveUserUuidColumn = uuidCopyColumn({ what: 'User UUID', testid: 'inactive-user-uuid', notify })
const inactiveUserFields = [
    {
        key: 'email',
        title: 'Email',
        render: (row: any) => visibleAddress(row.email)
    },
    {
        key: 'name',
        title: 'Name'
    },
    inactiveUserUuidColumn,
    {
        key: 'controls',
        title: 'Manage',
        render(row: any) {
            return h('div', [
                h(
                    NIcon,
                    {
                        title: 'Reactivate User',
                        class: 'icons clickable',
                        size: 25,
                        onClick: () => reactivateUser(row.uuid)
                    }, { default: () => h(Power20Regular) }
                )
            ])
        }
    }
]

const invitees: Ref<any[]> = ref([])

const inviteeFields = [
    {
        key: 'email',
        title: 'Email',
        render: (row: any) => visibleAddress(row.email)
    },
    {
        key: 'type',
        title: 'Org-Wide Permissions'
    },
    {
        key: 'challengeExpiry',
        title: 'Invitation Expiration'
    },
    {
        key: 'controls',
        title: 'Manage',
        render(row: any) {
            return h('div', [
                h(
                    NIcon,
                    {
                        title: 'Cancel Invitation',
                        class: 'icons clickable',
                        size: 25,
                        onClick: () => cancelInvite(row.email)
                    }, { default: () => h(Trash) }
                )
            ])
        }
    }
]

// User Group Fields
const userGroupFields = [
    {
        key: 'name',
        title: 'Group Name',
        render(row: any) {
            if (row.description && row.description.trim()) {
                return h('div', [
                    h('span', row.name),
                    h(
                        NTooltip,
                        {
                            trigger: 'hover'
                        }, 
                        {
                            trigger: () => {
                                return h(
                                    NIcon,
                                    {
                                        class: 'icons',
                                        size: 20,
                                        style: 'margin-left: 8px;'
                                    }, { default: () => h(Info20Regular) }
                                )
                            },
                            default: () => row.description
                        }
                    )
                ])
            } else {
                return h('div', row.name)
            }
        }
    },
    {
        key: 'userCount',
        title: 'Users',
        render(row: any) {
            const mergedUserDetails = new Map<string, any>()
            const allUserDetails = [...(row.userDetails || []), ...(row.manualUserDetails || [])]
            for (const userDetail of allUserDetails) {
                const userId = userDetail?.uuid || userDetail?.email
                if (userId && !mergedUserDetails.has(userId)) {
                    mergedUserDetails.set(userId, userDetail)
                }
            }

            const uniqueUserDetails = Array.from(mergedUserDetails.values())
            const userCount = uniqueUserDetails.length
            if (userCount > 0) {
                const userList = uniqueUserDetails.map((u: any) => `${u.name} (${u.email})`).join('\n')
                return h('div', [
                    h('span', `${userCount} ${userCount === 1 ? 'user' : 'users'}`),
                    h(
                        NTooltip,
                        {
                            trigger: 'hover'
                        }, 
                        {
                            trigger: () => {
                                return h(
                                    NIcon,
                                    {
                                        class: 'icons',
                                        size: 20,
                                        style: 'margin-left: 8px;'
                                    }, { default: () => h(Info20Regular) }
                                )
                            },
                            default: () => h('div', { style: 'white-space: pre-line;' }, userList)
                        }
                    )
                ])
            } else {
                return h('div', `${userCount} users`)
            }
        }
    },
    {
        key: 'permission',
        title: 'Org-Wide Permissions',
        render(row: any) {
            if (row.permissions && row.permissions.permissions && row.permissions.permissions.length) {
                const orgPermissions = row.permissions.permissions.filter((p: any) => 
                    p.scope === 'ORGANIZATION' && p.org === orgResolved.value && p.object === orgResolved.value
                )
                if (orgPermissions.length > 0) {
                    return h('div', commonFunctions.translatePermissionName(orgPermissions[0].type))
                }
            }
            return h('div', 'None')
        }
    },
    {
        key: 'connectedSsoGroups',
        title: 'SSO Groups',
        render(row: any) {
            const ssoGroups = row.connectedSsoGroups || []
            return h('div', ssoGroups.length > 0 ? ssoGroups.join(', ') : 'None')
        }
    },
    {
        key: 'status',
        title: 'Status',
        render(row: any) {
            if (row.status === 'INACTIVE') {
                return h('span', { style: 'color: #999; font-style: italic;' }, 'Inactive')
            }
            return h('span', { style: 'color: #18a058;' }, 'Active')
        }
    },
    {
        key: 'controls',
        title: 'Manage',
        render(row: any) {
            let els: any[] = []
            if (isOrgAdmin.value) {
                if (row.status === 'INACTIVE') {
                    els = [
                        h(
                            NButton,
                            {
                                type: 'success',
                                size: 'small',
                                onClick: () => openRestoreModal(row.uuid)
                            }, { default: () => 'Restore' }
                        )
                    ]
                } else {
                    els = [
                        h(
                            NIcon,
                            {
                                title: 'Edit User Group',
                                class: 'icons clickable',
                                size: 25,
                                onClick: () => editUserGroup(row.uuid)
                            }, { default: () => h(EditIcon) }
                        ),
                        h(
                            NIcon,
                            {
                                title: 'Delete User Group',
                                class: 'icons clickable',
                                size: 25,
                                onClick: () => deleteUserGroup(row.uuid)
                            }, { default: () => h(Trash) }
                        )
                    ]
                }
            }
            return h('div', els)
        }
    }
]

// ciIntegrationTableFields moved to OrgIntegrations.vue (now renders as
// per-card instance rows rather than a single flat table).

const props = defineProps<{
    orguuid?: string
}>()

const processingMode = ref(false)

// User Group Options
const userGroupStatusOptions = [
    { label: 'Active', value: 'ACTIVE' },
    { label: 'Inactive', value: 'INACTIVE' }
]

const userOptions: ComputedRef<any[]> = computed((): any => {
    return users.value.map((u: any) => ({
        label: `${u.name} (${u.email})`,
        value: u.uuid
    }))
})

function onCreateSsoGroup() {
    return '' // Return empty string for new SSO group entry
}

async function addApprovalRole () {
    if (newApprovalRole.value.id) {
        const updObj = {
            orgUuid: orgResolved.value,
            approvalRole: newApprovalRole.value
        }
        await store.dispatch('addApprovalRole', updObj)
        showCreateApprovalRole.value = false
        resetCreateApprovalRole()
    }
}

const defaultApprovalSetup = {
    roles: [
        { id: 'DEV', displayView: 'Developer' },
        { id: 'QA', displayView: 'QA' },
        { id: 'AUTO_QA', displayView: 'Automated QA' },
        { id: 'RLZ_MGR', displayView: 'Release Manager' },
        { id: 'LEGAL', displayView: 'Legal' },
        { id: 'APPSEC', displayView: 'Security Reviewer' },
        { id: 'PRODSEC', displayView: 'Product Security Reviewer' }
    ],
    entries: [
        { approvalName: 'Build Verified', approvalRoles: ['DEV'] },
        { approvalName: 'Tests Passed', approvalRoles: ['QA'] },
        { approvalName: 'Automated Tests Passed', approvalRoles: ['AUTO_QA'] },
        { approvalName: 'Legal Compliance Approved', approvalRoles: ['LEGAL'] },
        { approvalName: 'Security Review Passed', approvalRoles: ['APPSEC'] },
        { approvalName: 'Security Risk Accepted', approvalRoles: ['PRODSEC'] },
        { approvalName: 'Release Authorized', approvalRoles: ['RLZ_MGR'] }
    ],
    policies: [
        {
            policyName: 'Full Compliance (CRA, SOC2, ISO 27001)',
            approvalEntries: [
                'Build Verified',
                'Tests Passed',
                'Legal Compliance Approved',
                'Security Review Passed',
                'Security Risk Accepted',
                'Release Authorized'
            ]
        },
        {
            policyName: 'Internal Component',
            approvalEntries: [
                'Tests Passed',
                'Security Review Passed',
                'Release Authorized'
            ]
        }
    ],
    outputEvents: [
        {
            name: 'Reject',
            type: 'RELEASE_LIFECYCLE_CHANGE',
            toReleaseLifecycle: 'REJECTED'
        },
        {
            name: 'Set Ready to Ship',
            type: 'RELEASE_LIFECYCLE_CHANGE',
            toReleaseLifecycle: 'READY_TO_SHIP'
        }
    ],
    inputEventTemplates: [
        {
            name: 'Reject on Disapproval',
            lifecycleStates: ['DRAFT', 'ASSEMBLED', 'READY_TO_SHIP'],
            approvalState: 'DISAPPROVED',
            matchOperator: 'OR',
            outputEvents: ['Reject']
        },
        {
            name: 'Ready to Ship on All Approvals',
            lifecycleStates: ['DRAFT', 'ASSEMBLED'],
            approvalState: 'APPROVED',
            matchOperator: 'AND',
            outputEvents: ['Set Ready to Ship']
        }
    ]
}

function getDefaultPolicyInputEvents (approvalEntries: string[]) {
    return defaultApprovalSetup.inputEventTemplates.map((event: any) => ({
        ...commonFunctions.deepCopy(event),
        approvalEntries: [...approvalEntries]
    }))
}

const defaultApprovalEvidenceRows = [
    {
        uuid: 'build-verified',
        evidence: 'Build Verified',
        cra: 'software build integrity and reproducibility',
        iso27001: 'change validation before deployment',
        soc2: 'controlled build and deployment process'
    },
    {
        uuid: 'tests-passed',
        evidence: 'Tests Passed',
        cra: 'secure development and product validation',
        iso27001: 'system testing prior to release',
        soc2: 'change verification and reliability testing'
    },
    {
        uuid: 'legal-compliance-approved',
        evidence: 'Legal Compliance Approved',
        cra: 'regulatory and licensing compliance',
        iso27001: 'contractual, licensing, and regulatory obligations',
        soc2: 'compliance and governance controls'
    },
    {
        uuid: 'security-review-passed',
        evidence: 'Security Review Passed',
        cra: 'vulnerability evaluation and security assessment',
        iso27001: 'security risk identification and assessment',
        soc2: 'security control review and vulnerability management'
    },
    {
        uuid: 'security-risk-accepted',
        evidence: 'Security Risk Accepted',
        cra: 'documented risk management decision',
        iso27001: 'formal risk acceptance by responsible authority',
        soc2: 'management approval of residual risk'
    },
    {
        uuid: 'release-authorized',
        evidence: 'Release Authorized',
        cra: 'manufacturer accountability for placing product on market',
        iso27001: 'formal change approval before production',
        soc2: 'authorized production deployment'
    }
]

const defaultApprovalEvidenceColumns: DataTableColumns<any> = [
    {
        title: 'Evidence',
        key: 'evidence'
    },
    {
        title: 'CRA',
        key: 'cra'
    },
    {
        title: 'ISO 27001',
        key: 'iso27001'
    },
    {
        title: 'SOC2',
        key: 'soc2'
    }
]

const showPopulateApprovalDefaultsButton = computed((): boolean => {
    // Only show when the org is genuinely empty across roles, entries, AND
    // policies — i.e. a fresh setup. Once the operator has configured any
    // of the three, hide the button to avoid re-running the seeder by
    // accident (the seeder is per-name idempotent, but the button on a
    // partially-configured org would still be confusing).
    if (!isWritable.value) return false
    const rolesEmpty = !(myorg.value?.approvalRoles?.length)
    const entriesEmpty = !(orgApprovalEntries.value?.length)
    const policiesEmpty = !(approvalPoliciesFullData.value?.length)
    return rolesEmpty && entriesEmpty && policiesEmpty
})

async function gqlCreateApprovalEntryDirect (approvalName: string, approvalRoles: string[]) {
    const approvalEntry = {
        org: orgResolved.value,
        approvalName,
        approvalRequirements: approvalRoles.map((roleId: string) => ({
            allowedApprovalRoleIds: [roleId],
            requiredNumberOfApprovals: 1,
            permittedNumberOfDisapprovals: 0
        }))
    }

    const response = await graphqlClient.mutate({
        mutation: gql`
            mutation createApprovalEntry($approvalEntry: ApprovalEntryInput!) {
                createApprovalEntry(approvalEntry: $approvalEntry) {
                    uuid
                    approvalName
                }
            }`,
        variables: {
            approvalEntry
        },
        fetchPolicy: 'no-cache'
    })

    const data = response.data as any
    return data.createApprovalEntry
}

async function gqlCreateApprovalPolicyDirect (policyName: string, approvalEntries: string[]) {
    const entryIds = approvalEntries.map((entryName: string) => {
        const found = orgApprovalEntries.value.find((entry: any) => entry.approvalName === entryName)
        if (!found) throw new Error(`Unable to find approval entry ${entryName}`)
        return found.uuid
    })

    const response = await graphqlClient.mutate({
        mutation: gql`
            mutation createApprovalPolicy($approvalPolicy: ApprovalPolicyInput!) {
                createApprovalPolicy(approvalPolicy: $approvalPolicy) {
                    uuid
                    policyName
                }
            }`,
        variables: {
            approvalPolicy: {
                org: orgResolved.value,
                policyName,
                resourceGroup: '',
                approvalMappings: [],
                approvalEntries: entryIds
            }
        },
        fetchPolicy: 'no-cache'
    })

    const data = response.data as any
    return data.createApprovalPolicy
}

function buildPredefinedCelExpression (event: any): string {
    // Predefined input-event templates use the policy-aware macros exposed
    // by CelEvaluatorService instead of expanding individual approval-entry
    // UUIDs. The macros pull from the wrapped approvals map seeded with
    // every entry on the policy, so the templates stay correct as the
    // policy's entry list changes (no need to regenerate the CEL string
    // when a new entry is added/removed).
    //
    // (state, matchOperator) → macro mapping:
    //   DISAPPROVED + OR  → release.anyDisapproved
    //   APPROVED    + OR  → release.anyApproved
    //   APPROVED    + AND → approvals.all(k, approvals[k] == "APPROVED")
    //   DISAPPROVED + AND → approvals.all(k, approvals[k] == "DISAPPROVED")
    const lifecyclePart = `release.lifecycle in [${event.lifecycleStates.map((s: string) => `"${s}"`).join(', ')}]`
    let approvalExpression = ''
    if (event.matchOperator === 'OR') {
        approvalExpression = event.approvalState === 'DISAPPROVED'
            ? 'release.anyDisapproved'
            : 'release.anyApproved'
    } else {
        // AND — every entry must match the requested state. all() iterates
        // over the seeded keys (every policy entry) so this is true only
        // when no UNSET / mismatched entries remain.
        approvalExpression = `approvals.all(k, approvals[k] == "${event.approvalState}")`
    }
    return `${lifecyclePart} && ${approvalExpression}`
}

async function populateApprovalDefaults () {
    populateApprovalDefaultsProcessing.value = true
    try {
        // Collect existing role ids so we don't try to recreate roles a user
        // may already have set up manually. addApprovalRole would otherwise
        // 4xx on duplicates and abort the whole population step.
        const existingRoleIds = new Set<string>(
            (myorg.value?.approvalRoles || []).map((r: any) => r.id)
        )
        for (const role of defaultApprovalSetup.roles) {
            if (existingRoleIds.has(role.id)) continue
            await store.dispatch('addApprovalRole', {
                orgUuid: orgResolved.value,
                approvalRole: role
            })
        }

        await fetchApprovalEntries()

        const existingEntryNames = new Set<string>(
            (orgApprovalEntries.value || []).map((e: any) => e.approvalName)
        )
        for (const entry of defaultApprovalSetup.entries) {
            if (existingEntryNames.has(entry.approvalName)) continue
            await gqlCreateApprovalEntryDirect(entry.approvalName, entry.approvalRoles)
        }

        await fetchApprovalEntries()

        // Existing policy names by lower-cased value — case-insensitive
        // dedupe avoids "Internal Component" colliding with "internal
        // component" while still letting users type cosmetically different
        // names by hand if they really want.
        const existingPolicyNames = new Set<string>(
            (approvalPoliciesFullData.value || []).map((p: any) => (p.policyName || '').toLowerCase())
        )

        for (const policy of defaultApprovalSetup.policies) {
            if (existingPolicyNames.has(policy.policyName.toLowerCase())) continue
            const createdPolicy = await gqlCreateApprovalPolicyDirect(
                policy.policyName,
                policy.approvalEntries
            )

            await fetchApprovalPolicies()

            selectPolicyForGlobalEvents(createdPolicy.uuid)

            globalOutputEvents.value = defaultApprovalSetup.outputEvents.map((event: any) => ({
                ...commonFunctions.deepCopy(event)
            }))
            await saveGlobalOutputEvents()

            const outputEventIdByName: Record<string, string> = {}
            globalOutputEvents.value.forEach((event: any) => {
                outputEventIdByName[event.name] = event.uuid
            })

            globalInputEvents.value = getDefaultPolicyInputEvents(policy.approvalEntries).map((event: any) => ({
                name: event.name,
                celExpression: buildPredefinedCelExpression(event),
                outputEvents: event.outputEvents.map((outputEventName: string) => outputEventIdByName[outputEventName]).filter(Boolean)
            }))
            await saveGlobalInputEvents()
        }

        await fetchApprovalPolicies()
        showPopulateApprovalDefaultsModal.value = false
        notify('success', 'Success', 'Default approval setup populated successfully.')
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message || String(err)))
    } finally {
        populateApprovalDefaultsProcessing.value = false
    }
}

function resetCreateApprovalRole () {
    newApprovalRole.value = {
        id: '',
        displayView: ''
    }
}

// The three delete functions below assume the caller has already
// confirmed via n-popconfirm in the table render. Each just runs the
// mutation and notifies on outcome — no swalWrapper / SwalData.
async function deleteApprovalRole (approvalRoleId: string) {
    try {
        const org = await store.dispatch('deleteApprovalRole', {
            orgUuid: orgResolved.value,
            approvalRoleId
        })
        if (org && org.uuid) {
            notify('success', 'Deleted', 'Successfully deleted approval role ' + approvalRoleId)
        } else {
            notify('error', 'Failed to Delete', 'There was an error deleting approval role')
        }
    } catch (err: any) {
        notify('error', 'Failed to Delete', commonFunctions.parseGraphQLError(err.message))
    }
}

async function deleteApprovalPolicy (policyUuid: string, policyName?: string) {
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation archiveApprovalPolicy($approvalPolicyUuid: ID!) {
                    archiveApprovalPolicy(approvalPolicyUuid: $approvalPolicyUuid) {
                        uuid
                        status
                        policyName
                    }
                }`,
            variables: { approvalPolicyUuid: policyUuid },
            fetchPolicy: 'no-cache'
        })
        if (response.data?.archiveApprovalPolicy?.status === 'ARCHIVED') {
            notify('success', 'Archived', 'Successfully archived approval policy ' + response.data.archiveApprovalPolicy.policyName)
            fetchApprovalPolicies()
        } else {
            notify('error', 'Failed to Archive', 'There was an error archiving approval policy')
        }
    } catch (err: any) {
        notify('error', 'Failed to Archive', commonFunctions.parseGraphQLError(err.message))
    }
}

async function deleteApprovalEntry (approvalEntryUuid: string, approvalEntryName?: string) {
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation archiveApprovalEntry($approvalEntryUuid: ID!) {
                    archiveApprovalEntry(approvalEntryUuid: $approvalEntryUuid) {
                        uuid
                        status
                        approvalName
                    }
                }`,
            variables: { approvalEntryUuid },
            fetchPolicy: 'no-cache'
        })
        if (response.data?.archiveApprovalEntry?.status === 'ARCHIVED') {
            notify('success', 'Archived', 'Successfully archived approval entry ' + response.data.archiveApprovalEntry.approvalName)
            fetchApprovalEntries()
        } else {
            notify('error', 'Failed to Archive', 'There was an error archiving approval entry')
        }
    } catch (err: any) {
        notify('error', 'Failed to Archive', commonFunctions.parseGraphQLError(err.message))
    }
}

async function createApp() {
    if (newappname.value) {
        let appObj = {
            name: newappname.value,
            org: orgResolved.value
        }
        await store.dispatch('createResourceGroup', appObj)
        newappname.value = ''
        showCreateResourceGroupModal.value = false
        notify('success', 'Created', 'Successfully created resourceGroup ' + appObj.name)
    }
}

async function loadIgnoreViolation() {
    if (!myorg.value?.ignoreViolation) return
    const iv = myorg.value.ignoreViolation
    ignoreViolation.licenseViolationRegexIgnore = iv.licenseViolationRegexIgnore || []
    ignoreViolation.securityViolationRegexIgnore = iv.securityViolationRegexIgnore || []
    ignoreViolation.operationalViolationRegexIgnore = iv.operationalViolationRegexIgnore || []
}

async function saveIgnoreViolation() {
    savingIgnoreViolation.value = true
    try {
        const resp = await graphqlClient.mutate({
            mutation: gql`
                mutation updateOrganizationIgnoreViolation($orgUuid: ID!, $ignoreViolation: IgnoreViolationInput!) {
                    updateOrganizationIgnoreViolation(orgUuid: $orgUuid, ignoreViolation: $ignoreViolation) {
                        uuid
                        ignoreViolation {
                            licenseViolationRegexIgnore
                            securityViolationRegexIgnore
                            operationalViolationRegexIgnore
                        }
                    }
                }`,
            variables: {
                orgUuid: orgResolved.value,
                ignoreViolation: {
                    licenseViolationRegexIgnore: ignoreViolation.licenseViolationRegexIgnore,
                    securityViolationRegexIgnore: ignoreViolation.securityViolationRegexIgnore,
                    operationalViolationRegexIgnore: ignoreViolation.operationalViolationRegexIgnore
                }
            },
            fetchPolicy: 'no-cache'
        })
        
        const result = (resp.data as any)?.updateOrganizationIgnoreViolation
        if (result) {
            notify('success', 'Ignore Patterns Saved', 'Violation ignore patterns updated successfully.')
        } else {
            notify('warning', 'Save Warning', 'Save completed but no response received.')
        }
    } catch (err: any) {
        notify('error', 'Save Failed', err.message || 'Failed to save violation ignore patterns.')
    } finally {
        savingIgnoreViolation.value = false
    }
}

// Default view is a Pro-only org setting fetched by its own document (the
// boot-time organizations query must keep working on a backend without it)
// and saved by its own mutation call for the same reason.
const orgDefaultView = ref<DashboardView>('security')
const savingOrgDefaultView = ref(false)
const defaultViewOptions = DASHBOARD_VIEWS.map((v) => ({ label: DASHBOARD_VIEW_LABELS[v], value: v }))
async function loadOrgDefaultView() {
    orgDefaultView.value = (await store.dispatch('fetchOrgDefaultView', orgResolved.value)) || 'security'
}
async function saveOrgDefaultView() {
    savingOrgDefaultView.value = true
    try {
        await graphqlClient.mutate({
            mutation: gql`
                mutation updateOrganizationDefaultView($orgUuid: ID!, $settings: SettingsInput!) {
                    updateOrganizationSettings(orgUuid: $orgUuid, settings: $settings) {
                        uuid
                        settings {
                            defaultView
                        }
                    }
                }`,
            variables: {
                orgUuid: orgResolved.value,
                settings: { defaultView: dashboardViewToWire(orgDefaultView.value) }
            }
        })
        notify('success', 'Saved', `Default view set to ${DASHBOARD_VIEW_LABELS[orgDefaultView.value]}`)
    } catch (err: any) {
        console.error('Error saving default view:', err)
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    } finally {
        savingOrgDefaultView.value = false
    }
}

/**
 * What the four prose fields held when this form last agreed with the server.
 *
 * proseDiff reads it to tell an untouched field (omit) from an emptied one (send '', a
 * deliberate clear), so it must be refreshed from every write that COMMITS -- see
 * saveSubmissionTexts, which takes it from the mutation response rather than a follow-up read.
 * Reactive (FDAW-174) so submissionTextsDirty re-evaluates when a save writes it.
 */
const proseBaseline: Record<string, string> = reactive({})
/** FDAW-174: the Save texts button is enabled only while one of the four texts differs from the baseline. */
const submissionTextsDirty: ComputedRef<boolean> = computed((): boolean => proseDirty(orgSettings, proseBaseline))

/**
 * The export toggle as a Boolean for n-switch, mapped to the two-member enum on save.
 *
 * A Boolean in the FORM and an enum on the WIRE: the schema deliberately uses an enum so the
 * field can grow a third state without breaking published clients, but there are two states
 * to choose between today and a switch is what an operator expects for that. The mapping
 * lives in one place, here, so the form cannot invent a value the schema does not declare.
 */
/**
 * Whether this backend declares the field at all.
 *
 * The store sets it false when the organizations query had to fall back to its core document,
 * which is how a CE mirror predating the deferred sync behaves. The toggle is hidden then,
 * and the field is never sent -- so the shared settings mutation stays valid.
 */
const supportInjectionSupported: ComputedRef<boolean> = computed((): boolean =>
    store.state.supportInjectionSupported !== false)

/**
 * Whether this backend offers SBOM export signing (SCORE-35). The "SBOM export signing" panel
 * probes it with its own list query and reports a schema-drift refusal through `unsupported`;
 * the store keeps the answer for the session, as it does supportInjectionSupported.
 */
const sbomSigningSupported: ComputedRef<boolean> = computed((): boolean =>
    store.state.sbomSigningSupported !== false)

function markSbomSigningUnsupported () {
    store.commit('SET_SBOM_SIGNING_SUPPORTED', false)
}

/**
 * Whether this backend offers the declared licence (SCORE-42). Any of the three surfaces
 * (this panel, a component's settings, a release's Meta tab) latches it false for the session
 * when its own read is refused as schema drift; a failed request does not.
 */
const declaredLicenseSupported: ComputedRef<boolean> = computed((): boolean =>
    store.state.declaredLicenseSupported !== false)

function markDeclaredLicenseUnsupported () {
    store.commit('SET_DECLARED_LICENSE_SUPPORTED', false)
}

const supportInjectionEnabled: Ref<boolean> = ref(false)
const supportInjectionBaseline: Ref<boolean> = ref(false)
// License seats (TPF-168): the default organization's ssoUsersWithoutRole, absent = REFUSE.
const ssoUsersWithoutRole: Ref<SsoUsersWithoutRole> = ref(SsoUsersWithoutRole.REFUSE)
const ssoUsersWithoutRoleBaseline: Ref<SsoUsersWithoutRole> = ref(SsoUsersWithoutRole.REFUSE)

async function loadOrgSettings() {
    await loadOrgDefaultView()
    const s = myorg.value?.settings
    orgSettings.justificationMandatory = s?.justificationMandatory || false
    orgSettings.reviewItemPriorityLevels = s?.reviewItemPriorityLevels ?? 3
    orgSettings.agentSessionIdleCloseHours = idleCloseHoursOf(s)
    orgSettings.branchSuffixMode = (s?.branchSuffixMode && s.branchSuffixMode !== 'INHERIT') ? s.branchSuffixMode : 'APPEND'
    orgSettings.vexComplianceFramework = s?.vexComplianceFramework || 'NONE'
    orgSettings.sidPurlMode = (s?.sidPurlMode as SidPurlMode) || 'DISABLED'
    // Defensive copy so the form's edits don't mutate Vuex state directly.
    orgSettings.sidAuthoritySegments = Array.isArray(s?.sidAuthoritySegments)
        ? [...s.sidAuthoritySegments]
        : []
    // ENABLED is the only truthy value; anything else -- DISABLED, null, unset, or a state
    // this build does not know -- reads as off, which matches the server's own default rule.
    supportInjectionEnabled.value = supportInjectionFromSettings(s)
    supportInjectionBaseline.value = supportInjectionEnabled.value
    ssoUsersWithoutRole.value = ssoUsersWithoutRoleOf(s)
    ssoUsersWithoutRoleBaseline.value = ssoUsersWithoutRole.value
    // FDAW-174: this re-read also runs after a General save; a text typed and not yet saved under
    // Regulatory keeps its text and baseline, every other text takes the stored value.
    const reseeded = reseedProse(orgSettings, proseBaseline, s)
    for (const f of FDA_PROSE_FIELDS) {
        orgSettings[f] = reseeded.current[f]
        proseBaseline[f] = reseeded.baseline[f]
    }
    scrollToLabelingTextOnce()
}

// FDAW-78 3.6 (C5): the Medical device tab links here with this hash; once the settings have loaded,
// the Submission and labeling text heading is scrolled into view, once per page visit.
// FDAW-240 (FDAW-239 Finding 2): the Regulatory pane's blocks render above the heading after this, so the
// heading is followed until the page settles or the user acts (anchorFollow.ts), not scrolled once.
let labelingTextScrolled = false
let stopLabelingFollow: (() => void) | null = null
function scrollToLabelingTextOnce () {
    if (!labelingTextScrolled && route.hash === SUBMISSION_TEXTS_HASH) {
        labelingTextScrolled = true
        stopLabelingFollow = followAnchor(LABELING_TEXT_ANCHOR_ID)
    }
}
// a route-driven tab change has no pointer event, so it ends the follow here
watch([currentTab, adminSubTab], () => { stopLabelingFollow?.(); stopLabelingFollow = null })
onBeforeUnmount(() => { stopLabelingFollow?.(); stopLabelingFollow = null })

/**
 * The organization settings save, one document for the General save and the Save texts of the
 * Regulatory sub-tab (FDAW-174), so both select the same fields back.
 */
const UPDATE_ORG_SETTINGS = gql`
        mutation updateOrganizationSettings($orgUuid: ID!, $settings: SettingsInput!) {
            updateOrganizationSettings(orgUuid: $orgUuid, settings: $settings) {
                uuid
                name
                terminology {
                    featureSetLabel
                }
                ignoreViolation {
                    licenseViolationRegexIgnore
                    securityViolationRegexIgnore
                    operationalViolationRegexIgnore
                }
                settings {
                    justificationMandatory
                    reviewItemPriorityLevels
                    agentSessionIdleCloseHours
                    branchSuffixMode
                    vexComplianceFramework
                    sidPurlMode
                    sidAuthoritySegments
                    fdaAssessmentNarrative
                    fdaPatchesMayCeaseStatement
                    fdaRiskTransferProcessRef
                    fdaRiskIncreasesNotice
                    ssoUsersWithoutRole
                }
            }
        }`

async function saveOrgSettings() {
    // Trim first — keeps the input forgiving and the stored shape clean. The server
    // rejects leading/trailing whitespace anyway, but trimming locally handles
    // half-typed rows the user forgot to delete.
    const trimmedSegments = orgSettings.sidAuthoritySegments
        .map(s => (s ?? '').trim())
        .filter(s => s.length > 0)
    // Mirrors the server's ENABLED_STRICT-requires-segments check, using the trimmed list
    // so " " and "" don't silently pass.
    if (orgSettings.sidPurlMode === 'ENABLED_STRICT' && trimmedSegments.length === 0) {
        notify('error', 'sid PURL', 'Enabled — strict mode requires at least one authority segment.')
        return
    }
    savingOrgSettings.value = true
    try {
        const resp = await graphqlClient.mutate({
            mutation: UPDATE_ORG_SETTINGS,
            variables: {
                orgUuid: orgResolved.value,
                settings: {
                    justificationMandatory: orgSettings.justificationMandatory,
                    reviewItemPriorityLevels: orgSettings.reviewItemPriorityLevels,
                    agentSessionIdleCloseHours: orgSettings.agentSessionIdleCloseHours,
                    branchSuffixMode: orgSettings.branchSuffixMode,
                    vexComplianceFramework: orgSettings.vexComplianceFramework,
                    sidPurlMode: orgSettings.sidPurlMode,
                    // DISABLED implies "no segments"; sending an empty list lets the server
                    // null them out cleanly per applySidPurlPatch.
                    sidAuthoritySegments: orgSettings.sidPurlMode === 'DISABLED' ? [] : trimmedSegments,
                    // Sent only when actually changed: the mutation is a PATCH, and an
                    // unchanged field has no business in it. The four submission and labeling
                    // texts are not sent here; they have their own Save (saveSubmissionTexts).
                    ...(supportInjectionSupported.value
                        && supportInjectionEnabled.value !== supportInjectionBaseline.value
                        ? { supportInjection: supportInjectionEnabled.value ? 'ENABLED' : 'DISABLED' }
                        : {}),
                    // Default organization only, and only when changed (PATCH).
                    ...ssoUsersWithoutRoleInput(myorg.value?.type === 'DEFAULT',
                        ssoUsersWithoutRole.value, ssoUsersWithoutRoleBaseline.value)
                }
            },
            fetchPolicy: 'no-cache'
        })

        const result = (resp.data as any)?.updateOrganizationSettings
        if (result) {
            // GRAFT THE ACCEPTED supportInjection BACK ON before committing.
            //
            // The mutation deliberately does not select this field (see the comment below:
            // selecting it makes the whole document invalid on a CE backend that lacks it).
            // But UPDATE_ORGANIZATION REPLACES the stored organization, so committing the
            // raw response dropped supportInjection out of the store entirely. Re-entering
            // this page then hydrated the toggle from the store, read undefined, and rendered
            // OFF while the backend held ENABLED -- and because the mutation only sends the
            // field when it differs from that (now wrong) baseline, DISABLED could not be
            // sent at all without a hard reload. An operator could turn the disclosure on and
            // be told by this screen that it was off.
            //
            // Grafting rather than re-fetching: this is the same claim the baseline
            // assignment below already makes, that a mutation which did not throw accepted
            // what it was sent. A fetchMyOrganizations round trip would assert no more than
            // that and could fail on its own, leaving the store stale after a committed save.
            // Only when the field is supported -- on a CE mirror it must stay absent.
            // The stored organization is passed in so the commit MERGES rather than replaces:
            // the mutation returns a partial org, and UPDATE_ORGANIZATION overwrites whatever
            // it is given. Without this, every field the mutation does not select -- type,
            // approvalRoles -- was wiped from the store on every settings save.
            store.commit('UPDATE_ORGANIZATION', organizationToCommit(
                result, supportInjectionSupported.value, supportInjectionEnabled.value,
                myorg.value))
            // BEFORE anything that can throw. The mutation has COMMITTED by this point, so
            // the baseline it implies is now the truth, and it is already in hand -- the
            // mutation selects all four fields. Refreshing it via the re-read below instead
            // meant a failed re-read left the baseline stale AND reported the committed
            // save as a failure; the operator's next clear then compared '' against a stale
            // '', omitted the field, and said "Settings Saved" while the server still held
            // the text. That is fabricated prose reaching a patient-facing document, which
            // is the exact failure this feature exists to prevent.
            const savedSettings = (result as any)?.settings
            // NOT selected back from the mutation. Adding supportInjection to the response
            // selection makes the WHOLE updateOrganizationSettings document invalid on a
            // backend without the field -- so every save, including the four prose slots and
            // sid PURL, would fail on a CE mirror. The baseline advances to what the server
            // just ACCEPTED instead, which it did accept: the field is only ever sent when
            // the toggle is supported, and a rejected mutation lands in the catch below with
            // the baseline untouched.
            supportInjectionBaseline.value = supportInjectionEnabled.value
            ssoUsersWithoutRole.value = ssoUsersWithoutRoleOf(savedSettings)
            ssoUsersWithoutRoleBaseline.value = ssoUsersWithoutRole.value
            notify('success', 'Settings Saved', 'Organization settings updated successfully.')
        } else {
            notify('warning', 'Save Warning', 'Save completed but no response received.')
        }
    } catch (err: any) {
        notify('error', 'Save Failed', commonFunctions.extractGraphQLErrorMessage(err))
    } finally {
        savingOrgSettings.value = false
    }

    // Deliberately AFTER the try and outside it: this is a convenience re-read that syncs
    // the non-prose fields with whatever the server canonicalised. It does a network round
    // trip and can fail on its own; when it does, the save above still happened and has
    // already been reported honestly, so a failure here must not be dressed up as one.
    try {
        await loadOrgSettings()
    } catch (err: any) {
        notify('warning', 'Refresh Failed',
            'Settings were saved, but reloading them failed. Reload the page to see the stored values.')
    }
}

/**
 * FDAW-174: Save texts on the Regulatory sub-tab sends only the four texts, diffed against the
 * baseline (untouched omitted, an emptied field sent as '', a deliberate clear). It commits with
 * supported=false: this save did not send supportInjection, so it must not assert one, and the
 * General tab's unsaved switch stays out of the store. The baseline comes from the mutation's own
 * response (see proseBaselineFrom), and there is no re-read, so the General form keeps its edits.
 */
async function saveSubmissionTexts() {
    savingOrgSettings.value = true
    try {
        const resp = await graphqlClient.mutate({
            mutation: UPDATE_ORG_SETTINGS,
            variables: {
                orgUuid: orgResolved.value,
                settings: proseDiff(orgSettings, proseBaseline)
            },
            fetchPolicy: 'no-cache'
        })
        const result = (resp.data as any)?.updateOrganizationSettings
        if (result) {
            store.commit('UPDATE_ORGANIZATION', organizationToCommit(result, false, false, myorg.value))
            const refreshed = proseBaselineFrom((result as any)?.settings)
            for (const f of FDA_PROSE_FIELDS) {
                orgSettings[f] = refreshed[f]
                proseBaseline[f] = refreshed[f]
            }
            notify('success', 'Saved', 'Submission and labeling text saved')
        } else {
            notify('warning', 'Save Warning', 'Save completed but no response received.')
        }
    } catch (err: any) {
        notify('error', 'Save Failed', commonFunctions.extractGraphQLErrorMessage(err))
    } finally {
        savingOrgSettings.value = false
    }
}

// D-Track / base-integration / BEAR / CI-integration mutations all moved to
// OrgIntegrations.vue (the Integrations tab owns its own data layer now).

function deleteKey (row: any) {
    return apiKeyControls.deleteApiKey(row, (row.status === 'REQUESTED' || row.status === 'DENIED' ? 'the request ' : 'the key ') + keyLabelOf(row))
}
function editKey(uuid: string) {
    const key = programmaticAccessKeys.value.filter((k: any) => (k.uuid === uuid))
    selectedKey.value = commonFunctions.deepCopy(key[0])
    // locate permission for approvals
    const perm = selectedKey.value.permissions.permissions.filter((up: any) =>
        (up.scope === 'ORGANIZATION' && up.org === up.object && up.org === orgResolved.value)
    )
    if (perm && perm.length) {
        selectedKey.value.approvals = perm[0].approvals
    } else {
        selectedKey.value.approvals = []
    }
    showOrgSettingsProgPermissionsModal.value = true
}

const scopedObjectNameCache = new Map<string, string>()

async function resolveScopedObjectName(scope: string, objectId: string): Promise<string> {
    const cacheKey = `${scope}:${objectId}`
    const cached = scopedObjectNameCache.get(cacheKey)
    if (cached) return cached

    if (scope === 'BOARD') {
        // Not cached: the board list loads with the editor, and an early miss must not stick.
        return boardNameOf(orgBoards.value, objectId) ?? objectId
    }

    if (scope === 'PERSPECTIVE') {
        const perspective = perspectives.value.find((p: any) => p.uuid === objectId)
        const resolved = perspective ? perspective.name : objectId
        scopedObjectNameCache.set(cacheKey, resolved)
        return resolved
    }

    if (scope === 'INSTANCE') {
        // INSTANCE scope covers both clusters and per-namespace instances.
        // Use the same display shape ScopedPermissions.vue's `instanceLabel`
        // produces so the loaded perm matches what "Add instance"/"Add cluster"
        // would have created.
        const obj = orgInstancesAndClusters.value.find((x: any) => x.uuid === objectId)
        if (!obj) {
            scopedObjectNameCache.set(cacheKey, objectId)
            return objectId
        }
        let resolved: string
        if (obj.instanceType === constants.InstanceType.CLUSTER_INSTANCE) {
            const parent = orgClusters.value.find((c: any) => Array.isArray(c.instances) && c.instances.includes(obj.uuid))
            const parentName = parent ? parent.name : '(cluster)'
            resolved = `${parentName} / ${obj.namespace || obj.uuid}`
        } else if (obj.instanceType === constants.InstanceType.CLUSTER) {
            resolved = obj.name || obj.uri || obj.uuid
        } else {
            resolved = obj.uri || obj.name || obj.uuid
        }
        scopedObjectNameCache.set(cacheKey, resolved)
        return resolved
    }

    const knownComponent = allComponents.value.find((c: any) => c.uuid === objectId)
    if (knownComponent) {
        scopedObjectNameCache.set(cacheKey, knownComponent.name)
        return knownComponent.name
    }

    try {
        const fetchedComponent = await store.dispatch('fetchComponent', objectId)
        const resolved = fetchedComponent?.name || objectId
        scopedObjectNameCache.set(cacheKey, resolved)
        return resolved
    } catch {
        scopedObjectNameCache.set(cacheKey, objectId)
        return objectId
    }
}

async function editUser(email: string) {
    const user = users.value.filter(u => (u.email === email))
    selectedUser.value = commonFunctions.deepCopy(user[0])
    await Promise.all([
        loadPerspectives(),
        loadBoardNames(),
        store.dispatch('fetchComponents', orgResolved.value),
        store.dispatch('fetchProducts', orgResolved.value)
    ])
    // locate permission for approvals and instance permissions
    let perm: any
    instancePermissions.value = {}
    const scopedPerms: any[] = []
    for (const up of selectedUser.value.permissions.permissions) {
        if (up.scope === 'ORGANIZATION' && up.org === up.object && up.org === orgResolved.value) {
            perm = up
        } else if (up.scope === 'INSTANCE' && up.org === orgResolved.value) {
            instancePermissions.value[up.object] = up.type
        } else if ((up.scope === 'PERSPECTIVE' || up.scope === 'COMPONENT' || up.scope === 'BOARD') && up.org === orgResolved.value) {
            // BOARD among them: the save replaces the whole set, so a grant left out here is dropped (task 428b4a71).
            const objectName = await resolveScopedObjectName(up.scope, up.object)
            scopedPerms.push({
                scope: up.scope,
                objectId: up.object,
                objectName,
                type: up.type,
                functions: up.functions || [],
                approvals: up.approvals || []
            })
        }
    }

    selectedUser.value.approvals = commonFunctions.deepCopy(perm.approvals)
    selectedUser.value.type = perm.type
    selectedUserType.value = perm.type

    userScopedPermissions.value = {
        orgPermission: {
            type: perm.type || 'NONE',
            functions: perm.functions || [],
            approvals: commonFunctions.deepCopy(perm.approvals) || []
        },
        scopedPermissions: scopedPerms
    }
    userScopedPermissionsOriginal.value = commonFunctions.deepCopy(userScopedPermissions.value)

    userModalTab.value = 'permissions'
    showOrgSettingsUserPermissionsModal.value = true
}
async function genFreeFormApiKey() {
    const swalResult = await Swal.fire({
        title: 'Are you sure?',
        text: FREEFORM_CREATE_CONFIRM,
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, create it!',
        cancelButtonText: 'No, cancel it'
    })
    if (swalResult.value) {
        await createOrgKey('FREEFORM', null, 'Free Form API Key')
    }
}

function extractOrgWidePermission(user: any) {
    const perm = user.permissions.permissions.filter((up: any) =>
        (up.scope === 'ORGANIZATION' && up.org === up.object && up.org === orgResolved.value)
    )
    return commonFunctions.translatePermissionName(perm[0].type)
}

function translatePermissionScopeName(scope: string) {
    switch (scope) {
    case 'ORGANIZATION': return 'Organization'
    case 'PERSPECTIVE': return 'Perspective'
    case 'COMPONENT': return 'Component'
    case 'INSTANCE': return 'Instance'
    default: return scope
    }
}

async function genApiKey() {
    let swalObject: SweetAlertOptions = {
        title: 'Pick Key Type',
        text: 'Choose Type For Your New Api Key',
        icon: 'warning',
        html:
            '<textarea id="swal-input-notes" placeholder="Notes" class="swal2-input">' ,
        input: 'select',
        inputOptions: ['Org-wide Read Only', 'Org-wide Read-Write', 'Approval and Artifact Upload'],
        inputPlaceholder: 'Select Key Type',
        preConfirm: (value: any) => {
            if(!value){
                Swal.showValidationMessage('You need to select key type!')
            }
        },
        showCancelButton: true,
        confirmButtonText: 'Generate it!',
        cancelButtonText: 'Cancel'
    }
    const swalResult = await Swal.fire({ ...swalObject })
    if (swalResult.dismiss === Swal.DismissReason.cancel) {
        Swal.fire({ titleText: 'Cancelled', text: 'Aborted API Key Generation', icon: 'error' })
    } else {
        const setKeyPayload = {
            orgUuid: orgResolved.value,
            apiType: '',
            notes: (<HTMLInputElement>document.getElementById('swal-input-notes'))!.value
        }
        if (swalResult.value === '0') {
            setKeyPayload.apiType = 'ORGANIZATION'
        } else if (swalResult.value === '1') {
            setKeyPayload.apiType = 'ORGANIZATION_RW'
        } else if (swalResult.value === '2') {
            setKeyPayload.apiType = 'APPROVAL'
        } else if (swalResult.value === '3') {
            genUserRegistryToken('PRIVATE', setKeyPayload.notes)
            return
        } else if (swalResult.value === '4') {
            genUserRegistryToken('PUBLIC', setKeyPayload.notes)
            return
        }
        await createOrgKey(setKeyPayload.apiType, setKeyPayload.notes || null, 'API Key')
    }
    
}
function getGeneratedRegistryTokenHTML(responseData: any) {
    return `
            <div style="text-align: left;">
            <p>Please record these data as you will see the Organization Registry Token only once (although you can re-generate it at any time):</p>
                <table style="width: 95%;">
                    <tr>
                        <td>
                            <strong>Username:</strong>
                        </td>
                        <td>
                            <textarea style="width: 100%;" disabled>${responseData.name}</textarea>
                        </td>
                    </tr>
                    <tr>
                        <td>
                            <strong>Token:</strong>
                        </td>
                        <td>
                            <textarea style="width: 100%;" disabled>${responseData.secret}</textarea>
                        </td>
                    </tr>
                </table>
            </div>
        `
}

async function genUserRegistryToken(type: string, notes: string) {

    let gqlResponse = await graphqlClient.mutate({
        mutation: gql`
                mutation setRegistryKey {
                    setRegistryKey(orgUuid: "${orgResolved.value}",
                        type: "${type}",
                        notes: "${notes}"
                    ) {
                        secret
                        id
                        name
                        disabled
                    }
                }`
    })
    loadProgrammaticAccessKeys(false)
    let newKeyMessage = getGeneratedRegistryTokenHTML(gqlResponse.data.setRegistryKey)      
    Swal.fire({
        title: 'Organization Registry Token',
        customClass: {popup: 'swal-wide'},
        // eslint-disable-next-line no-restricted-syntax -- getGeneratedRegistryTokenHTML: a registry user name and a token the server minted, no user text
        html: newKeyMessage,
        icon: 'success'
    })
}

async function inviteUser() {
    processingMode.value = true
    let isError = false
    let failureText = 'There was an error inviting ' + invitee.value.email
    // FDAW-360: pre-check; the server stays authoritative
    const hidden = hiddenCharacterTextAnyLength(invitee.value.email)
    if (hidden) {
        isError = true
        failureText = hidden
        processingMode.value = false
        notify('error', 'Failed to Invite', failureText)
        return
    }
    try {
        const resp = await graphqlClient.mutate({
            mutation: gql`
                            mutation inviteUser($invitationProperties: InviteUserInput!) {
                                inviteUser(invitationProperties: $invitationProperties) {
                                    uuid
                                }
                            }`,
            variables: {
                invitationProperties: invitee.value
            }
        })
        if (resp.data.inviteUser && resp.data.inviteUser.uuid) {
            notify('success', 'Invited', 'Successfully invited ' + invitee.value.email)
            resetInvitee()
            loadInvitedUsers(false)
        } else {
            isError = true
        }
    } catch (error: any) {
        console.error(error)
        isError = true
        // FDAW-259: the server's own text (a named refusal, or Internal server error with its ref)
        failureText = inviteFailureText(error)
    }
    processingMode.value = false
    if (isError) {
        notify('error', 'Failed to Invite', failureText)
    }
    //    store.dispatch('fetchMyOrganizations')
}

// User Group Functions
async function createUserGroup() {
    if (!newUserGroup.value.name.trim()) {
        notify('error', 'Validation Error', 'User group name is required')
        return
    }
    
    processingMode.value = true
    try {
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation createUserGroup($userGroup: CreateUserGroupInput!) {
                    createUserGroup(userGroup: $userGroup) {
                        uuid
                        name
                        description
                        status
                    }
                }`,
            variables: {
                userGroup: newUserGroup.value
            }
        })
        
        if (response.data && response.data.createUserGroup) {
            notify('success', 'Created', `Successfully created user group "${newUserGroup.value.name}"`)
            resetNewUserGroup()
            loadUserGroups()
        }
    } catch (error: any) {
        console.error('Error creating user group:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.message))
    }
    processingMode.value = false
}

async function updateUserGroup() {
    if (!selectedUserGroup.value.uuid) return
    
    try {
        const scopedData = userGroupScopedPermissions.value
        const orgPermType = scopedData.orgPermission.type
        const orgApprovals = scopedData.orgPermission.approvals || []
        const orgFunctions = scopedData.orgPermission.functions || []
        
        const permissions: any[] = []
        
        // Add organization-wide permission
        if (orgPermType && orgPermType !== 'NONE') {
            permissions.push({
                scope: 'ORGANIZATION',
                objectId: orgResolved.value,
                type: orgPermType,
                functions: orgFunctions,
                approvals: orgApprovals
            })
        }
        
        // Add per-scope permissions
        if (scopedData.scopedPermissions && scopedData.scopedPermissions.length) {
            for (const sp of scopedData.scopedPermissions) {
                if (sp.type && sp.type !== 'NONE') {
                    const spFunctions = sp.functions || []
                    permissions.push({
                        scope: sp.scope,
                        objectId: sp.objectId,
                        type: sp.type,
                        functions: spFunctions,
                        approvals: sp.approvals || []
                    })
                }
            }
        }
        
        // Assembled in utils so its omit-or-you-delete rules are unit-tested
        // rather than comment-protected -- see userGroupUpdateInput.ts.
        const updateInput = buildUserGroupUpdateInput(selectedUserGroup.value, permissions)
        
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation updateUserGroup($userGroup: UpdateUserGroupInput!) {
                    updateUserGroup(userGroup: $userGroup) {
                        uuid
                        name
                        description
                        status
                        users
                        connectedSsoGroups
                    }
                }`,
            variables: {
                userGroup: updateInput
            }
        })
        
        if (response.data && response.data.updateUserGroup) {
            notify('success', 'Updated', `Successfully updated user group "${selectedUserGroup.value.name}"`)
            showUserGroupPermissionsModal.value = false
            loadUserGroups()
        }
    } catch (error: any) {
        console.error('Error updating user group:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.message))
    }
}

async function editUserGroup(groupUuid: string) {
    const group = userGroups.value.find(g => g.uuid === groupUuid)
    if (group) {
        selectedUserGroup.value = commonFunctions.deepCopy(group)
        await Promise.all([
            loadPerspectives(),
            loadBoardNames(),
            store.dispatch('fetchComponents', orgResolved.value),
            store.dispatch('fetchProducts', orgResolved.value)
        ])
        
        let orgPerm: any = { type: 'NONE', functions: [], approvals: [] }
        const scopedPerms: any[] = []
        
        // Extract all permissions from the nested structure
        if (group.permissions && group.permissions.permissions && group.permissions.permissions.length) {
            for (const p of group.permissions.permissions) {
                if (p.scope === 'ORGANIZATION' && p.org === orgResolved.value && p.object === orgResolved.value) {
                    orgPerm = {
                        type: p.type || 'NONE',
                        functions: p.functions || [],
                        approvals: p.approvals || []
                    }
                } else if (editorKeepsScope(p.scope) && p.org === orgResolved.value) {
                    const objectName = await resolveScopedObjectName(p.scope, p.object)
                    scopedPerms.push({
                        scope: p.scope,
                        objectId: p.object,
                        objectName,
                        type: p.type,
                        functions: p.functions || [],
                        approvals: p.approvals || []
                    })
                }
            }
        }
        
        selectedUserGroup.value.orgPermissionType = orgPerm.type
        selectedUserGroup.value.approvals = orgPerm.approvals
        
        userGroupScopedPermissions.value = {
            orgPermission: commonFunctions.deepCopy(orgPerm),
            scopedPermissions: scopedPerms
        }
        userGroupScopedPermissionsOriginal.value = commonFunctions.deepCopy(userGroupScopedPermissions.value)
        
        // Ensure arrays are initialized
        selectedUserGroup.value.users = selectedUserGroup.value.users || []
        selectedUserGroup.value.manualUsers = selectedUserGroup.value.manualUsers || []
        selectedUserGroup.value.connectedSsoGroups = selectedUserGroup.value.connectedSsoGroups || []
        selectedUserGroupOriginal.value = commonFunctions.deepCopy(getUserGroupEditableState(selectedUserGroup.value))
        restoreMode.value = false
        showUserGroupPermissionsModal.value = true
    }
}

async function deleteUserGroup(groupUuid: string) {
    const group = userGroups.value.find(g => g.uuid === groupUuid)
    if (!group) return
    
    const swalResp = await Swal.fire({
        title: 'Are you sure?',
        text: `Are you sure you want to deactivate the user group "${group.name}"?`,
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes!',
        cancelButtonText: 'No!'
    })
    
    if (swalResp.value) {
        try {
            const response = await graphqlClient.mutate({
                mutation: gql`
                    mutation updateUserGroup($userGroup: UpdateUserGroupInput!) {
                        updateUserGroup(userGroup: $userGroup) {
                            uuid
                            name
                            status
                        }
                    }`,
                variables: {
                    userGroup: {
                        groupId: groupUuid,
                        status: 'INACTIVE'
                    }
                }
            })
            
            if (response.data && response.data.updateUserGroup) {
                notify('success', 'Deactivated!', `The user group "${group.name}" has been deactivated.`)
                loadUserGroups()
            }
        } catch (error: any) {
            console.error('Error deactivating user group:', error)
            notify('error', 'Error', commonFunctions.parseGraphQLError(error.message))
        }
    } else if (swalResp.dismiss === Swal.DismissReason.cancel) {
        notify('error', 'Cancelled', 'The user group remains active.')
    }
}

async function openRestoreModal(groupUuid: string) {
    const group = userGroups.value.find(g => g.uuid === groupUuid)
    if (!group) return
    await editUserGroup(groupUuid)
    restoreMode.value = true
}

async function confirmRestoreUserGroup() {
    if (!selectedUserGroup.value.uuid) return
    
    try {
        const scopedData = userGroupScopedPermissions.value
        const orgPermType = scopedData.orgPermission.type
        const orgApprovals = scopedData.orgPermission.approvals || []
        const orgFunctions = scopedData.orgPermission.functions || []
        
        const permissions: any[] = []
        
        if (orgPermType && orgPermType !== 'NONE') {
            permissions.push({
                scope: 'ORGANIZATION',
                objectId: orgResolved.value,
                type: orgPermType,
                functions: orgFunctions,
                approvals: orgApprovals
            })
        }
        
        // Add per-scope permissions
        if (scopedData.scopedPermissions && scopedData.scopedPermissions.length) {
            for (const sp of scopedData.scopedPermissions) {
                if (sp.type && sp.type !== 'NONE') {
                    const spFunctions = sp.functions || []
                    permissions.push({
                        scope: sp.scope,
                        objectId: sp.objectId,
                        type: sp.type,
                        functions: spFunctions,
                        approvals: sp.approvals || []
                    })
                }
            }
        }
        
        const updateInput = {
            groupId: selectedUserGroup.value.uuid,
            name: selectedUserGroup.value.name,
            description: selectedUserGroup.value.description,
            manualUsers: selectedUserGroup.value.manualUsers || [],
            status: 'ACTIVE',
            connectedSsoGroups: selectedUserGroup.value.connectedSsoGroups || [],
            permissions
        }
        
        const response = await graphqlClient.mutate({
            mutation: gql`
                mutation updateUserGroup($userGroup: UpdateUserGroupInput!) {
                    updateUserGroup(userGroup: $userGroup) {
                        uuid
                        name
                        description
                        status
                        users
                        connectedSsoGroups
                    }
                }`,
            variables: {
                userGroup: updateInput
            }
        })
        
        if (response.data && response.data.updateUserGroup) {
            notify('success', 'Restored!', `The user group "${selectedUserGroup.value.name}" has been restored.`)
            restoreMode.value = false
            showUserGroupPermissionsModal.value = false
            loadUserGroups()
        }
    } catch (error: any) {
        console.error('Error restoring user group:', error)
        notify('error', 'Error', commonFunctions.parseGraphQLError(error.message))
    }
}

function initializeResourceGroup() {
    if (!myapp.value.uuid) {
        myapp.value = resourceGroups.value.find((app: any) => app.uuid === '00000000-0000-0000-0000-000000000000')
    }
}

async function loadCiIntegrations(useCache: boolean) {
    if (myUser.value && myUser.value.installationType !== 'OSS') {
        let cachePolicy: FetchPolicy = "network-only"
        if (useCache) cachePolicy = "cache-first"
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
                    org: orgResolved.value
                },
                fetchPolicy: cachePolicy
            })
            if (resp.data && resp.data.ciIntegrations) {
                ciIntegrations.value = resp.data.ciIntegrations
            }
        } catch (err) { 
            console.error(err)
        }
    }
}

async function loadProgrammaticAccessKeys(useCache: boolean) {
    keyCombinedPermissions.value = {}
    let cachePolicy: FetchPolicy = "network-only"
    if (useCache) cachePolicy = "cache-first"
    const resp = await graphqlClient.query({
        query: gql`
                          query apiKeys($orgUuid: ID!) {
                                 apiKeys(orgUuid: $orgUuid) {
                                    uuid
                                    object
                                    type
                                    keyOrder
                                    lastUpdatedBy
                                    accessDate
                                    createdDate
                                    notes
                                    deniedReason
                                    status
                                    holder
                                    adminDisabled
                                    sessionMaxMinutes
                                    declaredName
                                    secretExpiresDays
                                    declarative { appliedAt source { repo path commit } }
                                    federation { provider issuer owner repository repositoryUri repositoryId ownerId pinnedDate lastRef lastRunId lastActor }
                                    secrets { slot active createdDate lastUsedDate expiresDate }
                                    boundAgents {
                                        uuid
                                        name
                                        displayName
                                    }
                                    permissions {
                                        permissions {
                                            org
                                            scope
                                            object
                                            type
                                            meta
                                            approvals
                                            functions
                                        }
                                    }
                                }
                            }`,
        variables: {
            orgUuid: orgResolved.value
        },
        fetchPolicy: cachePolicy
    })
    // Always run the formatter — formatValuesForApiKeys handles an
    // empty users.value gracefully (updatedByName falls back to '').
    // The previous skip-when-empty branch left raw rows in
    // programmaticAccessKeys, which the FREEFORM table's computed
    // could later re-format once users loaded but the Programmatic
    // Access table never could because its computed doesn't re-run
    // formatValuesForApiKeys.
    programmaticAccessKeys.value = (resp.data.apiKeys || [])
        .map((key: any) => formatValuesForApiKeys(key))
    probeKeyGroupOps()
}

async function handleTabSwitch(tabName: string) {
    // Update current tab
    currentTab.value = tabName

    // Update router query parameter
    await router.push({
        query: { ...route.query, tab: tabName }
    })

    loadTabSpecificData(tabName)
}

async function handlePolicySubTabSwitch(tabName: string) {
    policySubTab.value = tabName
    await router.push({
        query: { ...route.query, policyTab: tabName }
    })
}

async function handleAuditSubTabSwitch(tabName: string) {
    auditSubTab.value = tabName
    await router.push({
        query: { ...route.query, auditTab: tabName }
    })
}

async function handleAdminSubTabSwitch(tabName: string) {
    adminSubTab.value = tabName
    await router.push({
        query: { ...route.query, adminTab: tabName }
    })
    loadAdminSubTabData(tabName)
}

async function loadInvitedUsers(useCache: boolean) {
    let cachePolicy: FetchPolicy = "network-only"
    if (useCache) cachePolicy = "cache-first"
    const resp = await graphqlClient.query({
        query: gql`
                          query adminOrganization($org: ID!) {
                                 adminOrganization(org: $org) {
                                    uuid
                                    invitees {
                                        email
                                        type
                                        challengeExpiry
                                    }
                                }
                            }`,
        variables: {
            org: orgResolved.value
        },
        fetchPolicy: cachePolicy
    })
    invitees.value = resp.data.adminOrganization.invitees
}

function formatValuesForApiKeys (apiKeyEntry: any) {
    const updEntry = Object.assign({}, apiKeyEntry)
    // the raw instant, kept for sorting newest first (createdDate below becomes display text)
    updEntry['createdDateIso'] = apiKeyEntry['createdDate'] || ''
    // to the minute in 24h form (2026-10-06, 13:55): short enough to sit on one line of the Activity column
    updEntry['createdDate'] = fmtKeyDate(apiKeyEntry['createdDate'])
    // the raw instant too, so the Last accessed column sorts by time, not by display text ('' when never accessed)
    updEntry['accessDateIso'] = apiKeyEntry['accessDate'] || ''
    updEntry['accessDate'] = apiKeyEntry['accessDate'] ? fmtKeyDate(apiKeyEntry['accessDate']) : 'Never'
    if (apiKeyEntry['lastUpdatedBy'] && users.value.find((user) => user.uuid === apiKeyEntry['lastUpdatedBy'])) {
        const updater = users.value.find((user) => user.uuid === apiKeyEntry['lastUpdatedBy'])
        updEntry['updatedByName'] = updater['name'] || updater['email'] || ''
    } else {
        updEntry['updatedByName'] = ''
    }
    return updEntry
}

async function removeUser(userUuid: string) {
    let userDisplay = users.value.find(u => (u.uuid === userUuid)).name
    if (!userDisplay) userDisplay = users.value.find(u => (u.uuid === userUuid)).email
    const swalResult = await Swal.fire({
        titleText: 'Are you sure you want to remove the user ' + userDisplay + '?',
        text: 'If you proceed, this user will not be able to access this organization, until reinvited.',
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, remove!',
        cancelButtonText: 'No, cancel it'
    })

    if (swalResult.value) {
        try {
            const resp = await graphqlClient.mutate({
                mutation: gql`
                            mutation removeUser($org: ID!, $user: ID!) {
                                removeUser(org: $org, user: $user)
                            }`,
                variables: {
                    user: userUuid,
                    org: orgResolved.value
                }
            })
            if (resp.data.removeUser) {
                notify('success', 'Removed', `Removed the user ${userDisplay} from the organization successfully!`)
            } else {
                notify('error', 'Error', `Error when removing the user ${userDisplay} from the organization!`)
            }
            loadUsers()
        } catch (e: any) {
            console.error(e)
            notify('error', 'Error', `Error when removing the user ${userDisplay} from the organization!`)
        }
    } else if (swalResult.dismiss === Swal.DismissReason.cancel) {
        notify('error', 'Cancelled', 'User removal cancelled.')
    }
}

async function inactivateUser(userUuid: string) {
    const user = users.value.find(u => u.uuid === userUuid)
    const userDisplay = user?.name || user?.email || userUuid
    const swalResult = await Swal.fire({
        titleText: `Are you sure you want to inactivate the user ${userDisplay}?`,
        text: 'If you proceed, this user will be inactivated and will no longer be able to access the system.',
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, inactivate!',
        cancelButtonText: 'No, cancel'
    })

    if (swalResult.value) {
        try {
            await graphqlClient.mutate({
                mutation: gql`
                    mutation inactivateUser($userUuid: ID!) {
                        inactivateUser(userUuid: $userUuid) {
                            uuid
                            status
                        }
                    }`,
                variables: { userUuid }
            })
            notify('success', 'Inactivated', `User ${userDisplay} has been inactivated successfully.`)
            showOrgSettingsUserPermissionsModal.value = false
            await loadUsers()
        } catch (e: any) {
            console.error(e)
            notify('error', 'Error', `Failed to inactivate user ${userDisplay}: ${commonFunctions.parseGraphQLError(e.message)}`)
        }
    }
}

async function reactivateUser(userUuid: string) {
    const user = users.value.find(u => u.uuid === userUuid)
    const userDisplay = user?.name || user?.email || userUuid
    const swalResult = await Swal.fire({
        titleText: `Are you sure you want to reactivate the user ${userDisplay}?`,
        text: 'If you proceed, this user will be reactivated and will regain access to the system.',
        icon: 'warning',
        showCancelButton: true,
        confirmButtonText: 'Yes, reactivate!',
        cancelButtonText: 'No, cancel'
    })

    if (swalResult.value) {
        try {
            await graphqlClient.mutate({
                mutation: gql`
                    mutation reactivateUser($userUuid: ID!) {
                        reactivateUser(userUuid: $userUuid) {
                            uuid
                            status
                        }
                    }`,
                variables: { userUuid }
            })
            notify('success', 'Reactivated', `User ${userDisplay} has been reactivated successfully.`)
            await loadUsers()
        } catch (e: any) {
            console.error(e)
            notify('error', 'Error', `Failed to reactivate user ${userDisplay}: ${commonFunctions.parseGraphQLError(e.message)}`)
        }
    }
}

async function cancelInvite(email: string) {
    let isSuccess = false
    try {
        const resp = await graphqlClient.mutate({
            mutation: gql`
                            mutation cancelInvite($org: ID!, $userEmail: String!) {
                                    cancelInvite(org: $org, userEmail: $userEmail) {
                                        uuid
                                    }
                                }`,
            variables: {
                userEmail: email,
                org: orgResolved.value
            }
        })
        if (resp.data.cancelInvite && resp.data.cancelInvite.uuid) isSuccess = true
        invitees.value = resp.data.cancelInvite.invitees
    } catch (e: any) {
        console.error(e)
    }

    if (isSuccess) {
        loadInvitedUsers(false)
        notify('success', 'Cancelled', `Invitation for the user ${email} cancelled successfully!`)
    } else {
        notify('error', 'Error', `Error when cancelling invitation for the user ${email}!`)
    }
    
}

function resolveApprovals(permissions: any) {
    let approvals: any
    let perm = permissions.permissions.filter((up: any) =>
        (up.scope === 'ORGANIZATION' && up.org === up.object && up.org === orgResolved.value)
    )
    if (perm && perm.length) {
        approvals = ''
        perm[0].approvals.forEach((ap: any) => {
            approvals += ap + ' '
        })
    }
    return approvals
}

function showRegistryCommands() {
    showComponentRegistryModal.value = true
}

async function updateKeyPermissions() {
    try {
        const response = await graphqlClient.query({
            query: gql`
                mutation setApprovalsOnApiKey($apiKeyUuid: ID!, $approvals: [String], $notes: String) {
                    setApprovalsOnApiKey(apiKeyUuid: $apiKeyUuid, approvals: $approvals, notes: $notes) {
                        uuid
                        object
                        type
                        keyOrder
                        lastUpdatedBy
                        accessDate
                        createdDate
                        notes
                        permissions {
                            permissions {
                                org
                                scope
                                object
                                type
                                meta
                                approvals
                            }
                        }
                    }
                }`
            ,
            variables: { 
                apiKeyUuid: selectedKey.value.uuid,
                approvals: selectedKey.value.approvals,
                notes: selectedKey.value.notes
            },
            fetchPolicy: 'no-cache'
        })

        // reload rather than splice the mutation's row in: it carries a subset of the fields, unformatted
        await loadProgrammaticAccessKeys(false)
        showOrgSettingsProgPermissionsModal.value = false
        notify('success', 'Created', 'Saved key permissions successfully!')
    } catch (e: any) {
        notify('error', 'Error', e)
    }
}

async function updateUserPermissions() {
    const permissions: any[] = []
    
    // Add instance permissions (legacy)
    if (instancePermissions.value && Object.keys(instancePermissions.value).length) {
        Object.keys(instancePermissions.value).forEach(inst => {
            const perm = {
                org: orgResolved.value,
                scope: 'INSTANCE',
                type: instancePermissions.value[inst],
                object: inst
            }
            permissions.push(perm)
        })
    }
    
    // Add scoped permissions (perspective, component) from ScopedPermissions component
    const scopedData = userScopedPermissions.value
    const orgPermType = scopedData.orgPermission.type
    const orgApprovals = scopedData.orgPermission.approvals || []
    const orgFunctions = scopedData.orgPermission.functions || []
    
    // Add org-level permission with functions and approvals
    if (orgPermType && orgPermType !== 'NONE') {
        permissions.push({
            org: orgResolved.value,
            scope: 'ORGANIZATION',
            type: orgPermType,
            object: orgResolved.value,
            functions: orgFunctions,
            approvals: orgApprovals
        })
    }
    
    // Add per-scope permissions
    if (scopedData.scopedPermissions && scopedData.scopedPermissions.length) {
        for (const sp of scopedData.scopedPermissions) {
            if (sp.type && sp.type !== 'NONE') {
                const spFunctions = sp.functions || []
                permissions.push({
                    org: orgResolved.value,
                    scope: sp.scope,
                    type: sp.type,
                    object: sp.objectId,
                    functions: spFunctions,
                    approvals: sp.approvals || []
                })
            }
        }
    }

    let isSuccess = true
    let errorOccurred = false

    try {
        const resp = await graphqlClient.mutate({
            mutation: gql`
                    mutation updateUserPermissions($permissions: [PermissionInput]) {
                        updateUserPermissions(orgUuid: "${orgResolved.value}", userUuid: "${selectedUser.value.uuid}",
                            permissionType: ${orgPermType}, permissions: $permissions) {
                            uuid
                        }
                    }`,
            variables: {
                'permissions': permissions
            }
        })
        if (!resp.data.updateUserPermissions || !resp.data.updateUserPermissions.uuid) isSuccess = false
    } catch (error: any) {
        console.error(error)
        isSuccess = false
        errorOccurred = true
        const errorMsg = commonFunctions.parseGraphQLError(error.message)
        notify('error', 'Error', `Failed to save user ${selectedUser.value.email} permissions: ${errorMsg}`)
    }

    if (isSuccess) {
        notify('success', 'Saved', `Saved user ${selectedUser.value.email} permissions successfully!`)
        await loadUsers()
    } else if (!errorOccurred) {
        notify('error', 'Error', `Failed to save user ${selectedUser.value.email} permissions. Please retry or contact support.`)
    }

    showOrgSettingsUserPermissionsModal.value = false
    selectedUser.value = {}
}

const orgRegistry: ComputedRef<any> = computed((): any => {
    let orgReg = false
    if (store.getters.myorg && store.getters.myorg.registryComponents) {
        orgReg = store.getters.myorg.registryComponents.length
    }
    return orgReg
})
const InstanceType = constants.InstanceType
const instances: ComputedRef<any> = computed((): any => {
    let instances = store.getters.instancesOfOrg(orgResolved.value)
    if (instances && instances.length) {
        instances = instances.filter((x: any) => x.revision === -1 && x.instanceType === InstanceType.STANDALONE_INSTANCE)
        if(instanceSearchString.value != ''){
            instances = instances.filter((x: any) => x.uri.toLowerCase().includes(instanceSearchString.value) )
        }
        // sort - TODO make sort configurable
        instances.sort((a: any, b: any) => {
            if (a.uri.toLowerCase() < b.uri.toLowerCase()) {
                return -1
            } else if (a.uri.toLowerCase() > b.uri.toLowerCase()) {
                return 1
            } else {
                return 0
            }
        })
    }
    let spawnInstanceObj = {
        uri: 'Spawn Instances',
        uuid: '00000000-0000-0000-0000-000000000002',
        org: orgResolved.value
    }
    instances.push(spawnInstanceObj)
    return instances
})
const clusters: ComputedRef<any> = computed((): any => {
    let instances = store.getters.instancesOfOrg(orgResolved.value)
    if (instances && instances.length) {
        instances = instances.filter((x: any) => x.revision === -1 && x.instanceType === InstanceType.CLUSTER)
       
        // sort - TODO make sort configurable
        instances.sort((a: any, b: any) => {
            if (a.uri.toLowerCase() < b.uri.toLowerCase()) {
                return -1
            } else if (a.uri.toLowerCase() > b.uri.toLowerCase()) {
                return 1
            } else {
                return 0
            }
        })
        instances.forEach((inst: any) => {
            let instanceChildren: any[] = []
            if(inst.instances && inst.instances.length)
                instanceChildren = store.getters.instancesOfOrg(orgResolved.value)
                    .filter((x: any) => inst.instances.includes(x.uuid))
                    .sort((a: { uuid: any }, b: { uuid: any }) => inst.instances.indexOf(a.uuid) - inst.instances.indexOf(b.uuid));
            inst.instanceChildren = instanceChildren

            return inst
        })
    }
    // instances = [{ name: 'All Clusters', uuid: '00000000-0000-0000-0000-000000000003', revision: -1 }, ...instances]
    return instances

})
const instanceSearchString: Ref<string> = ref('')
const filterInstances = async function(value: string){
    instanceSearchString.value = value
    console.log('instanceSearchString', instanceSearchString)
}
const userInstancePermissionColumns = [
    {
        key: 'instance',
        title: 'Instance',
        render: (row: any) => {
            return row.uri
        }
    },
    {
        key: 'permission',
        title: 'Permission',
        render: (row: any) => {
            let els: any[] = []
            permissionTypeSelections.value.forEach(pt => {
                els.push(h(NRadioButton, {value: pt.value}, {default: () => pt.value != 'NONE' ? pt.value : 'USER DEFAULT'}))
            })
            
            return h(NRadioGroup, {
                value: instancePermissions.value[row.uuid] === '' || !instancePermissions.value[row.uuid] ? 'NONE' : instancePermissions.value[row.uuid],
                'onUpdate:value': (value: string) => {
                    instancePermissions.value[row.uuid] = value
                    updateUserPermissions()
                }
            }, {
                default: () => els
            })
            
        }
    }

]
const userClusterPermissionColumns = [
    {
        key: 'cluster',
        title: 'Cluster',
        render: (row: any) => {
            return row.uri && row.uri != '' ? row.uri : row.name
        }
    },
    {
        key: 'ns',
        title: 'ns',
        render: (row: any) => {
            return row.namespace
        }
    },
    {
        key: 'permission',
        title: 'Permission',
        render: (row: any) => {
            let els: any[] = []
            let disabled = false
            if(row.instanceType === InstanceType.CLUSTER_INSTANCE){
                let cluster = store.getters.instancesOfOrg(orgResolved.value).find((x: any) => x.revision === -1 && x.instanceType === InstanceType.CLUSTER && x.instances.includes(row.uuid))
                if(cluster && cluster.uuid){
                    disabled = instancePermissions.value[cluster.uuid] === 'READ_WRITE'
                }
            }
            permissionTypeSelections.value.forEach(pt => {
                els.push(h(NRadioButton, {value: pt.value}, {default: () => pt.value != 'NONE' ? pt.value : 'USER DEFAULT'}))
            })
          
            return h(NRadioGroup, {
                value: disabled ? 'READ_WRITE' : instancePermissions.value[row.uuid] === '' || !instancePermissions.value[row.uuid] ? 'NONE' : instancePermissions.value[row.uuid],
                disabled: disabled,
                'onUpdate:value': (value: string) => {
                    instancePermissions.value[row.uuid] = value
                    updateUserPermissions()
                }
            }, {
                default: () => els
            })
            
        }
    }

]
const jiraIntegrationData: ComputedRef<any> = computed((): any => {
    if (store.getters.myorg && store.getters.myorg.jiraIntegrationData) {
        return store.getters.myorg.jiraIntegrationData
    }
    return false
})
const computedProgrammaticAccessKeys: ComputedRef<any> = computed((): any => {
    // scoped keys: everything that is not an RBAC key (FREEFORM, USER and FEDERATED have their own sub-tabs)
    // nor an EXTERNAL key (the External Keys sub-tab, which reads them itself)
    return programmaticAccessKeys.value.filter((k: any) => k.type !== 'FREEFORM' && k.type !== 'USER' && k.type !== 'FEDERATED' && k.type !== 'EXTERNAL').map((accesKey: any) => {
        if (accesKey.type === 'ORGANIZATION_RW' || accesKey.type === 'ORGANIZATION') {
            accesKey.object_val = store.getters.orgById(accesKey.object)?.name || 'Organization'
        } else if (accesKey.type === 'COMPONENT') {
            var proj = store.getters.componentById(accesKey.object)
            if (proj) {
                accesKey.object_val = proj.name
                accesKey.object_org = proj.org
            } else {
                accesKey.object_val = 'Archived Component'
            }
        } else if (accesKey.type === 'INSTANCE') {
            var inst = store.getters.instanceById(accesKey.object, -1)
            if (inst) {
                accesKey.object_val = inst.uri
                accesKey.object_org = inst.org
                accesKey.object_val = store.getters.instanceById(accesKey.object, -1).uri
            } else {
                accesKey.object_val = 'Archived Instance'
            }
        } else if (accesKey.type === 'CLUSTER') {
            const cluster = store.getters.instanceById(accesKey.object, -1)
            accesKey.object_val = cluster ? (cluster.name || cluster.uri) : 'Archived Cluster'
        } else if (accesKey.type === 'APPROVAL') {
            accesKey.object_val = store.getters.orgById(accesKey.object)?.name || 'Organization'
        } else if (accesKey.type === 'USER' || accesKey.type === 'REGISTRY_USER') {
            accesKey.object_val = accesKey.updatedByName
        }
        return accesKey
    }).sort(byNewestKey)
})
const computedFreeFormKeys: ComputedRef<any> = computed((): any => {
    // Don't re-run formatValuesForApiKeys — load-time format already
    // localized createdDate / accessDate, and a second pass on the
    // localized strings parses as Invalid Date. Users are loaded
    // before the keys (see loadTabSpecificData('freeFormKeys')) so
    // updatedByName is also already resolved at load time. The
    // computed exists only so the table re-renders if the underlying
    // ref mutates (post-edit reload).
    return programmaticAccessKeys.value.filter((k: any) => k.type === 'FREEFORM' && k.status !== 'REQUESTED' && k.status !== 'DENIED').map(withHolder).sort(byNewestKey)
})
/** A key named in a dialog or modal header: type word, name and short id, unique among the org's keys. */
function keyLabelOf (row: any): string {
    return apiKeyLabel(row, { withType: true, siblings: programmaticAccessKeys.value })
}
function withHolder (k: any) {
    if (!k.holder) return Object.assign({}, k, { holderName: '', holderLeft: false })
    const u = users.value.find((x: any) => x.uuid === k.holder)
    return Object.assign({}, k, { holderName: u ? (u.name || u.email) : 'left the organization', holderLeft: !u })
}
const computedFederatedIdentities: ComputedRef<any> = computed((): any => {
    return programmaticAccessKeys.value.filter((k: any) => k.type === 'FEDERATED')
})
const computedKeyRequests: ComputedRef<any> = computed((): any => {
    return programmaticAccessKeys.value.filter((k: any) => k.type === 'FREEFORM' && (k.status === 'REQUESTED' || k.status === 'DENIED')).map(withHolder).sort(byNewestKey)
})
async function resolveKeyRequest (row: any, approve: boolean) {
    // every request is for a Free Form key, so the request is named without the type word
    const request = apiKeyLabel(row, { siblings: programmaticAccessKeys.value })
    const from = row.holderLeft ? ' from a former member' : (row.holderName ? ` from ${row.holderName}` : '')
    let reason: string | null = null
    if (approve) {
        const r = await Swal.fire({ title: 'Approve this request?', text: `Request ${request}${from}. ` + 'The key becomes active with the permissions shown. The requester generates its secrets; you will not see them.', icon: 'question', showCancelButton: true, confirmButtonText: 'Approve' })
        if (!r.value) return
    } else {
        const r = await Swal.fire({ title: 'Deny this request?', text: `Request ${request}${from}.`, input: 'text', inputPlaceholder: 'Reason (shown to the requester)', inputAttributes: { maxlength: '256' }, showCancelButton: true, confirmButtonText: 'Deny' })
        if (!r.isConfirmed) return
        reason = r.value || null
    }
    try {
        await graphqlClient.mutate({ mutation: gql`mutation resolveApiKeyRequest($apiKeyUuid: ID!, $approve: Boolean!, $reason: String) { resolveApiKeyRequest(apiKeyUuid: $apiKeyUuid, approve: $approve, reason: $reason) { uuid status } }`, variables: { apiKeyUuid: row.uuid, approve, reason }, fetchPolicy: 'no-cache' })
        notify('success', approve ? 'Approved' : 'Denied', approve ? 'The requester can now generate secrets for this key' : 'Request denied'); loadProgrammaticAccessKeys(false)
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
async function reassignHolder (row: any) {
    const options: Record<string, string> = { '': '(no holder: admins mint the secrets)' }
    // SweetAlert2 renders select option labels as HTML; names and emails are user text
    for (const u of users.value) options[u.uuid] = escapeHtml(u.name ? `${u.name} (${u.email})` : u.email)
    const r = await Swal.fire({ title: 'Holder of this key', text: `Key ${keyLabelOf(row)}. ` + 'The holder is the only one who can generate or regenerate its secrets.', input: 'select', inputOptions: options, inputValue: row.holder || '', showCancelButton: true, confirmButtonText: 'Save' })
    if (!r.isConfirmed) return
    try {
        await graphqlClient.mutate({ mutation: gql`mutation setApiKeyHolder($apiKeyUuid: ID!, $holder: ID) { setApiKeyHolder(apiKeyUuid: $apiKeyUuid, holder: $holder) { uuid holder } }`, variables: { apiKeyUuid: row.uuid, holder: r.value || null }, fetchPolicy: 'no-cache' })
        notify('success', 'Saved', 'Holder updated'); loadProgrammaticAccessKeys(false)
    } catch (e: any) { notify('error', 'Error', commonFunctions.parseGraphQLError(e.message)) }
}
const keyRequestFields: Ref<any> = ref([
    ...apiKeyLeadColumns('keyRequests', () => programmaticAccessKeys.value, { testid: 'keyRequests-key-uuid', notify }),
    { key: 'holderName', width: 150, title: 'Requested By', sorter: apiKeySorters.holder },
    { key: 'createdDate', width: 130, title: 'Requested', sorter: apiKeySorters.created, defaultSortOrder: 'descend' },
    { key: 'status', width: 140, title: 'Status', render: apiKeyControls.statusCell },
    { key: 'proposed', width: 120, title: 'Proposed', render: (row: any) => { const n = (row.permissions?.permissions || []).length; return h('span', { class: n ? '' : 'text-muted' }, n ? `${n} permission${n === 1 ? '' : 's'}` : 'none proposed') } },
    apiKeyNotesColumn(220, 'Purpose / Notes'),
    {
        key: 'controls', title: 'Manage',
        render: (row: any) => {
            const els: any[] = [h(NIcon, { title: 'Review / Edit Permissions', class: 'icons clickable', size: 25, onClick: () => editRbacKey(row) }, { default: () => h(EditIcon) })]
            if (row.status === 'REQUESTED') {
                els.push(h(NButton, { size: 'tiny', type: 'primary', style: 'margin: 0 4px;', onClick: () => resolveKeyRequest(row, true) }, { default: () => 'Approve' }))
                els.push(h(NButton, { size: 'tiny', type: 'warning', style: 'margin-right: 4px;', onClick: () => resolveKeyRequest(row, false) }, { default: () => 'Deny' }))
            }
            els.push(h(NIcon, { title: 'Delete', class: 'icons clickable', size: 25, onClick: () => deleteKey(row) }, { default: () => h(Trash) }))
            return h('div', { style: 'display: flex; flex-wrap: wrap; align-items: center; row-gap: 3px;' }, els)
        }
    }
])
const computedUserKeys: ComputedRef<any> = computed((): any => {
    return programmaticAccessKeys.value.filter((k: any) => k.type === 'USER').map((k: any) => {
        const owner = users.value.find((u: any) => u.uuid === k.object)
        return Object.assign({}, k, { ownerName: owner ? (owner.name || owner.email) : 'Unknown user' })
    }).sort(byNewestKey)
})
const imageRegistry: ComputedRef<any> = computed((): any => {
    let content = '### OCI Container Images (Suitable for Docker and Helm):\n'
    content += '##### Image Namespaces: \n'
    content = content + '```bash\n'
    content += `${registryHost.value}/${orgResolved.value}-private\n`
    content += `${registryHost.value}/${orgResolved.value}-public\n`
    content += '```\n'
    content += '##### Login To OCI Registry with Docker: \n'
    content = content + '```bash\n'
    content += 'docker login ' + registryHost.value + ' -u \'<username>\' -p \'<token>\'\n'
    content += '```\n'
    content += '##### Push Image \n'
    content = content + '```bash\n'
    content += 'docker push ' + registryHost.value + '/' + orgResolved.value + '-private/<image_name>:<version>\n'
    content += 'docker push ' + registryHost.value + '/' + orgResolved.value + '-public/<image_name>:<version>\n'
    content += '```\n'
    content += '##### Pull Image \n'
    content = content + '```bash\n'
    content += 'docker pull ' + registryHost.value + '/' + orgResolved.value + '-private/<image_name>:<version>\n'
    content += 'docker pull ' + registryHost.value + '/' + orgResolved.value + '-public/<image_name>:<version>\n'
    content += '```\n'
    content += '##### Push Helm Chart\n'
    content = content + '```bash\n'
    content += `helm registry login -u '<username>' -p 'token' ${registryHost.value}\n`
    content += `helm package <chartdir>\n`
    content += 'helm push <chart.tgz> oci://' + registryHost.value + '/' + orgResolved.value + '-private\n'
    content += 'helm push <chart.tgz> oci://' + registryHost.value + '/' + orgResolved.value + '-public\n'
    content += '```\n'
    content += '##### Pull Helm Chart\n'
    content = content + '```bash\n'
    content += `helm registry login -u '<username>' -p 'token' ${registryHost.value}\n`
    content += 'helm pull oci://' + registryHost.value + '/' + orgResolved.value + '-private/<my-chart> --version <my-version>\n'
    content += 'helm pull oci://' + registryHost.value + '/' + orgResolved.value + '-public/<my-chart> --version <my-version>\n'
    content += '```\n'

    return Marked.parse(content)
})

const isWritable: Ref<boolean> = ref(false)
const userPermission: ComputedRef<any> = computed((): any => commonFunctions.getUserPermission(orgResolved.value, store.getters.myuser).org)
const environmentOptions: ComputedRef<any[]> = computed((): any => {
    return environmentTypes.value.map((et: string) => {
        return { 'label': et, 'value': et }
    })
})
const dataTableRowKey = (row: any) => row.uuid

const approvalEntryFields: DataTableColumns<any> = [
    {
        key: 'approvalName',
        title: 'Approval Name'
    },
    {
        key: 'approvalRoles',
        title: 'Required Approvals'
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 50,    
        render: (row: any) => {
            let els: any[] = []
            if (isWritable.value) {
                const deleteEl = h(NPopconfirm, {
                    onPositiveClick: () => deleteApprovalEntry(row.uuid, row.approvalName)
                }, {
                    trigger: () => h(NIcon, {
                        title: 'Delete Approval Entry',
                        class: 'icons clickable',
                        size: 20
                    }, { default: () => h(Trash) }),
                    default: () => `Delete approval entry "${row.approvalName}"? Approval policies referencing it will need to be updated.`
                })
                els.push(deleteEl)
            }
            if (!els.length) els = [h('div'), row.status]
            return els
        }
    }
]

const orgApprovalEntries: Ref<ApprovalEntry[]> = ref([])

const approvalEntryTableData: ComputedRef<any[]> = computed((): any => {
    const data = orgApprovalEntries.value.map(oae => {
        const approvalRoles = oae.approvalRequirements.flatMap(oaear => resolveApprovalRoles(oaear).map(r => r.displayView))
        return {
            uuid: oae.uuid,
            approvalName: oae.approvalName,
            approvalRoles: approvalRoles.toString()
        }
    })
    return data
})

async function fetchApprovalEntries () {
    const response = await graphqlClient.query({
        query: gql`
            query approvalEntriesOfOrg($orgUuid: ID!) {
                approvalEntriesOfOrg(orgUuid: $orgUuid) {
                    uuid
                    approvalName
                    approvalRequirements {
                        allowedApprovalRoleIds
                        allowedApprovalRoleIdExpanded {
                            id
                            displayView
                        }
                    }
                }
            }`,
        variables: {
            'orgUuid': orgResolved.value
        },
        fetchPolicy: 'no-cache'
    })

    orgApprovalEntries.value = response.data.approvalEntriesOfOrg
}

function approvalEntryCreated () {
    fetchApprovalEntries()
    showCreateApprovalEntry.value = false
}

function approvalPolicyCreated () {
    fetchApprovalPolicies()
    showCreateApprovalPolicy.value = false
}

const approvalPolicyFields: DataTableColumns<any> = [
    {
        key: 'policyName',
        title: 'Policy Name'
    },
    {
        key: 'approvalNames',
        title: 'Approval Names'
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 50,
        render: (row: any) => {
            let els: any[] = []
            if (isWritable.value) {
                const deleteEl = h(NPopconfirm, {
                    onPositiveClick: () => deleteApprovalPolicy(row.uuid, row.policyName)
                }, {
                    trigger: () => h(NIcon, {
                        title: 'Delete Approval Policy',
                        class: 'icons clickable',
                        size: 20
                    }, { default: () => h(Trash) }),
                    default: () => `Archive approval policy "${row.policyName}"? Components currently using it will fall back to org rules.`
                })
                els.push(deleteEl)
            }
            if (!els.length) els = [h('div'), row.status]
            return els
        }
    }
]

const approvalPolicyTableData: Ref<any[]> = ref([])
const approvalPoliciesFullData: Ref<any[]> = ref([])
// Deep-link support: `?policy=<uuid>` on the OrgSettings URL pre-
// selects an approval policy so links from ComponentView's
// "Effective policy:" provenance line land directly on the right row.
// The downstream loader (`loadApprovalPolicies()`) checks
// `selectedPolicyUuid.value` after fetching and runs the side-panel
// population for the matching policy automatically.
const selectedPolicyUuid: Ref<string> = ref(route.query.policy as string || '')
const globalOutputEvents: Ref<any[]> = ref([])
const globalInputEvents: Ref<any[]> = ref([])

const selectedPolicy = computed(() => {
    return approvalPoliciesFullData.value.find((p: any) => p.uuid === selectedPolicyUuid.value)
})

const showCreateGlobalOutputEventModal = ref(false)
const showCreateGlobalInputEventModal = ref(false)

const globalOutputEvent = ref({
    uuid: '',
    name: '',
    type: '',
    toReleaseLifecycle: null as string | null,
    integration: '',
    users: [] as string[],
    notificationMessage: '',
    vcs: '',
    eventType: '',
    clientPayload: '',
    schedule: '',
    includeSuppressed: false,
    celClientPayload: '' as string | null,
    snapshotApprovalEntry: null as string | null,
    snapshotLifecycle: null as string | null,
    approvedEnvironment: null as string | null,
    checkName: null as string | null,
    lockScope: 'BRANCH' as string,
    lockUnlockLevel: 'HUMAN' as string,
    lockAttestationRequirement: 'ANY' as string,
    lockReason: '' as string
})

const globalSnapshotMode = ref<'NONE' | 'APPROVAL' | 'LIFECYCLE'>('NONE')

function resetGlobalOutputEvent () {
    globalOutputEvent.value = {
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
        // Same cautious defaults the backend applies when a LOCK action leaves them unset.
        lockScope: 'BRANCH',
        lockUnlockLevel: 'HUMAN',
        lockAttestationRequirement: 'ANY',
        lockReason: ''
    }
    globalSnapshotMode.value = 'NONE'
}

// Sample templates the user can pre-fill into the EXTERNAL_VALIDATION
// output JSON / CEL fields and edit. The actual ReARM defaults are
// computed server-side at fire time (see SaasIntegrationService) — the
// templates below mirror the *shape* of the default and document the
// available CEL bindings inline so the user can iterate from there.
const EXTERNAL_VALIDATION_CLIENT_PAYLOAD_TEMPLATE = JSON.stringify({
    title: 'ReARM verdict',
    summary: 'Edit this static JSON to fully override ReARM\u2019s default check-run output.',
    text: 'Replace this body with markdown describing your custom output.\n\nNote: setting this field disables ReARM\u2019s automatic metrics summary. Use the Dynamic CEL field below if you need live per-release values.'
}, null, 2)

const EXTERNAL_VALIDATION_CEL_PAYLOAD_TEMPLATE =
    "'{\"title\":\"ReARM verdict: ' + release.lifecycle + '\",\"summary\":\"Release ' + release.version + ' \u2014 ' + string(release.criticalVulns) + ' critical, ' + string(release.highVulns) + ' high\",\"text\":\"Edit this CEL to customise per-release output. Bindings: release.version, release.lifecycle, release.criticalVulns, release.highVulns, release.mediumVulns, release.lowVulns, release.securityViolations, release.licenseViolations, release.operationalViolations.\"}'"

function populateGlobalOutputClientPayloadDefault () {
    globalOutputEvent.value.clientPayload = EXTERNAL_VALIDATION_CLIENT_PAYLOAD_TEMPLATE
}

function populateGlobalOutputCelClientPayloadDefault () {
    globalOutputEvent.value.celClientPayload = EXTERNAL_VALIDATION_CEL_PAYLOAD_TEMPLATE
}

const globalInputEvent: Ref<InputTriggerEvent> = ref({
    uuid: '',
    name: '',
    celExpression: '',
    outputEvents: [],
    outputEventsOnFalse: [],
    enabled: true,
    preconditionCelExpression: ''
})

const globalCelExpressionError = ref('')
// Incomplete clauses reported by the two builders; either blocks the rule's Save.
const globalRuleConditionIssues = ref<string[]>([])
const globalRulePreconditionIssues = ref<string[]>([])

function resetGlobalInputEvent () {
    globalInputEvent.value = {
        uuid: '',
        name: '',
        celExpression: '',
        outputEvents: [],
        outputEventsOnFalse: [],
        enabled: true,
        preconditionCelExpression: ''
    }
    globalCelExpressionError.value = ''
}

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
const outputTriggerTypeOptionsForSelect = computed(() => outputEventTypeOptionsForEdition(outputTriggerTypeOptions, myUser.value?.installationType))

// TEA-13: what resolves PUBLIC in this organization, for the badge on policy-wide TEA_PUBLISH rows.
// Read for writers only (the warning is for the person who can save); advisory, the confirmation in
// addGlobalOutputEvent reads fresh.
const teaOrgSources: Ref<TeaOrgPublicSources | null> = ref(null)

/** The two organization reads of design 3.4: the organization's own effective profile and every profile row. */
interface TeaOrgExposureRead { view: TeaEditorView | null, rows: TeaProfileRow[] }

/**
 * Reads the organization's TEA view and profile rows fresh and sets the badge's sources from them.
 * Answers the read, or null when it was not sent (CE, not a writer) or failed (logged; the badge is
 * then left off).
 */
async function loadTeaOrgExposure (): Promise<TeaOrgExposureRead | null> {
    if (!teaProfilesAvailable(myUser.value?.installationType) || !isWritable.value) {
        teaOrgSources.value = null
        return null
    }
    try {
        const [viewResp, rowsResp]: any[] = await Promise.all([
            loadTeaDocument(graphqlClient, { query: graphqlQueries.TeaProfileEditorViewGql, variables: { org: orgResolved.value, scope: 'ORGANIZATION', object: null }, fetchPolicy: 'no-cache' }),
            graphqlClient.query({ query: graphqlQueries.TeaProfilesOfOrgGql, variables: { org: orgResolved.value }, fetchPolicy: 'no-cache' }),
        ])
        const read: TeaOrgExposureRead = { view: viewResp.data.teaProfileEditorView ?? null, rows: rowsResp.data.teaProfilesOfOrg ?? [] }
        teaOrgSources.value = teaOrgPublicSources(read.view, read.rows)
        return read
    } catch (err: any) {
        console.error(err)
        teaOrgSources.value = null
        return null
    }
}

const externalValidationConclusionOptions = [
    {label: 'Success', value: 'success'},
    {label: 'Failure', value: 'failure'},
    {label: 'Neutral', value: 'neutral'},
    {label: 'Skipped', value: 'skipped'},
    {label: 'Cancelled', value: 'cancelled'}
]

const outputTriggerLifecycleOptions = constants.LifecycleValueOptions

const lifecycleOptions = constants.LifecycleOptions.map((lo: any) => {return {label: lo.label, value: lo.key}})

// All non-validation integrations — the workflow-trigger picker shows
// these. GitHub integrations whose ONLY capability is PR_VALIDATE
// (i.e. App credentials reserved for posting check-runs back to GitHub)
// are excluded so they don't show up as workflow-dispatch targets.
const ciIntegrationsForGlobalSelect = computed((): any => {
    return ciIntegrations.value
        .filter((ci: any) => {
            if (ci.type !== 'GITHUB') return true
            const caps: string[] = ci.capabilities || []
            // Has WORKFLOW_DISPATCH explicitly, or no capabilities asserted
            // (legacy / pre-capabilities rows fall back to "show it everywhere").
            return caps.length === 0 || caps.includes('WORKFLOW_DISPATCH')
        })
        .map((ci: any) => {
            return { label: ci.note + ' (' + ci.type + ')', value: ci.uuid }
        })
})

// Integrations that can post check-runs / PR comments back to GitHub —
// must be GITHUB-typed with the PR_VALIDATE capability.
const validationIntegrationsForGlobalSelect = computed((): any => {
    return ciIntegrations.value
        .filter((ci: any) => ci.type === 'GITHUB' && (ci.capabilities || []).includes('PR_VALIDATE'))
        .map((ci: any) => {
            return { label: ci.note, value: ci.uuid }
        })
})

const selectedGlobalCiIntegration = computed((): any => {
    if (globalOutputEvent.value.integration) {
        return ciIntegrations.value.find((ci: any) => ci.uuid === globalOutputEvent.value.integration)
    }
    return null
})

const globalApprovalEntryOptionsForTriggers = computed((): any => {
    if (!selectedPolicy.value) return []
    const entries = selectedPolicy.value.approvalEntryDetails || []
    return entries.map((aed: any) => {
        return {label: aed.approvalName, value: aed.uuid}
    })
})

const globalOutputEventsForInputForm = computed((): any => {
    return globalOutputEvents.value.map((ot: any) => {
        return {label: ot.name, value: ot.uuid}
    })
})

function selectPolicyForGlobalEvents(policyUuid: string) {
    if (selectedPolicyUuid.value === policyUuid) {
        selectedPolicyUuid.value = ''
        globalOutputEvents.value = []
        globalInputEvents.value = []
        return
    }
    selectedPolicyUuid.value = policyUuid
    const policy = approvalPoliciesFullData.value.find((p: any) => p.uuid === policyUuid)
    if (policy) {
        globalOutputEvents.value = policy.globalOutputEvents || []
        globalInputEvents.value = policy.globalInputEvents || []
    }
    loadTeaOrgExposure()
}

function approvalPolicyRowProps (row: any) {
    return {
        style: 'cursor: pointer;',
        onClick: () => selectPolicyForGlobalEvents(row.uuid)
    }
}

function approvalPolicyRowClassName (row: any) {
    return row.uuid === selectedPolicyUuid.value ? 'selected-policy-row' : ''
}

async function fetchApprovalPolicies () {
    const response = await graphqlClient.query({
        query: gql`
            query approvalPoliciesOfOrg($orgUuid: ID!) {
                approvalPoliciesOfOrg(orgUuid: $orgUuid) {
                    uuid
                    policyName
                    approvalEntryDetails {
                        uuid
                        approvalName
                    }
                    globalInputEvents {
                        uuid
                        name
                        celExpression
                        outputEvents
                        outputEventsOnFalse
                        scope
                        enabled
                        preconditionCelExpression
                    }
                    globalOutputEvents {
                        uuid
                        name
                        type
                        toReleaseLifecycle
                        integration
                        users
                        notificationMessage
                        vcs
                        eventType
                        clientPayload
                        schedule
                        scope
                        celClientPayload
                        includeSuppressed
                        snapshotApprovalEntry
                        snapshotLifecycle
                        approvedEnvironment
                        checkName
                        lockScope
                        lockUnlockLevel
                        lockAttestationRequirement
                        lockReason
                    }
                }
            }`,
        variables: {
            'orgUuid': orgResolved.value
        },
        fetchPolicy: 'no-cache'
    })
    const approvalPolicyResp = response.data.approvalPoliciesOfOrg
    approvalPoliciesFullData.value = approvalPolicyResp || []
    if (approvalPolicyResp && approvalPolicyResp.length) {
        approvalPolicyTableData.value = approvalPolicyResp.map((x: any) => {
            let approvalNames = ''
            if (x.approvalEntryDetails && x.approvalEntryDetails.length) {
                x.approvalEntryDetails.forEach((aed: any) => {
                    approvalNames += aed.approvalName + ', '
                })
                approvalNames = approvalNames.substring(0, approvalNames.length - 2)
            }
            return {
                uuid: x.uuid,
                policyName: x.policyName,
                approvalNames
            }
        })
        // If a policy was selected (either via prior row click or via
        // the `?policy=<uuid>` deep-link initialiser), populate the
        // side panel directly. Do NOT call selectPolicyForGlobalEvents
        // here — that function toggles when called with the already-
        // selected uuid, which would clear the selection on a
        // deep-link load.
        if (selectedPolicyUuid.value) {
            const policy = approvalPoliciesFullData.value.find((p: any) => p.uuid === selectedPolicyUuid.value)
            if (policy) {
                globalOutputEvents.value = policy.globalOutputEvents || []
                globalInputEvents.value = policy.globalInputEvents || []
            }
            loadTeaOrgExposure()
        }
    } else {
        approvalPolicyTableData.value = []
    }
}
async function saveGlobalOutputEvents () {
    try {
        const eventsToSave = globalOutputEvents.value.map((e: any) => {
            const ev: any = {
                uuid: e.uuid || undefined,
                name: e.name,
                type: e.type,
                toReleaseLifecycle: e.toReleaseLifecycle || undefined,
                integration: e.integration || undefined,
                users: e.users || [],
                notificationMessage: e.notificationMessage || undefined,
                vcs: e.vcs || undefined,
                eventType: e.eventType || undefined,
                clientPayload: e.clientPayload || undefined,
                schedule: e.schedule || undefined,
                celClientPayload: e.celClientPayload || undefined,
                snapshotApprovalEntry: e.snapshotApprovalEntry || undefined,
                snapshotLifecycle: e.snapshotLifecycle || undefined,
                approvedEnvironment: e.approvedEnvironment || undefined,
                checkName: e.checkName || undefined
            }
            return ev
        })
        const resp = await graphqlClient.mutate({
            mutation: gql`
                mutation setGlobalOutputEvents($approvalPolicyUuid: ID!, $events: [ReleaseOutputEventInput!]!) {
                    setGlobalOutputEvents(approvalPolicyUuid: $approvalPolicyUuid, events: $events) {
                        uuid
                        globalOutputEvents {
                            uuid
                            name
                            type
                            toReleaseLifecycle
                            integration
                            users
                            notificationMessage
                            vcs
                            eventType
                            clientPayload
                            schedule
                            scope
                            celClientPayload
                            snapshotApprovalEntry
                            snapshotLifecycle
                            approvedEnvironment
                            checkName
                        }
                    }
                }`,
            variables: {
                approvalPolicyUuid: selectedPolicyUuid.value,
                events: eventsToSave
            }
        })
        if (resp.data && resp.data.setGlobalOutputEvents) {
            globalOutputEvents.value = resp.data.setGlobalOutputEvents.globalOutputEvents || []
            // Update full data cache
            const policyIndex = approvalPoliciesFullData.value.findIndex((p: any) => p.uuid === selectedPolicyUuid.value)
            if (policyIndex > -1) {
                approvalPoliciesFullData.value[policyIndex].globalOutputEvents = globalOutputEvents.value
            }
            // TEA-13: the PUBLIC badge follows what was just saved.
            loadTeaOrgExposure()
        }
        notify('success', 'Success', 'Policy-wide actions saved.')
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    }
}

async function saveGlobalInputEvents () {
    try {
        const eventsToSave = globalInputEvents.value.map((e: any) => ({
            uuid: e.uuid || undefined,
            name: e.name,
            celExpression: e.celExpression || null,
            outputEvents: e.outputEvents || [],
            outputEventsOnFalse: e.outputEventsOnFalse || [],
            enabled: e.enabled !== false,  // default true; preserve explicit false
            preconditionCelExpression: e.preconditionCelExpression || null
        }))
        const resp = await graphqlClient.mutate({
            mutation: gql`
                mutation setGlobalInputEvents($approvalPolicyUuid: ID!, $events: [ReleaseInputEventInput!]!) {
                    setGlobalInputEvents(approvalPolicyUuid: $approvalPolicyUuid, events: $events) {
                        uuid
                        globalInputEvents {
                            uuid
                            name
                            celExpression
                            outputEvents
                            outputEventsOnFalse
                            scope
                            enabled
                            preconditionCelExpression
                        }
                    }
                }`,
            variables: {
                approvalPolicyUuid: selectedPolicyUuid.value,
                events: eventsToSave
            }
        })
        if (resp.data && resp.data.setGlobalInputEvents) {
            globalInputEvents.value = resp.data.setGlobalInputEvents.globalInputEvents || []
            const policyIndex = approvalPoliciesFullData.value.findIndex((p: any) => p.uuid === selectedPolicyUuid.value)
            if (policyIndex > -1) {
                approvalPoliciesFullData.value[policyIndex].globalInputEvents = globalInputEvents.value
            }
        }
        notify('success', 'Success', 'Policy-wide rules saved.')
    } catch (err: any) {
        notify('error', 'Error', commonFunctions.parseGraphQLError(err.message))
    }
}

// "+ Create new action" inside the rule modal sets this to 'true' or
// 'false' before opening the action-create modal. After save, the
// addGlobalOutputEvent handler diffs the post-save uuid list against
// this snapshot to find the new entry and appends its uuid back to
// the rule's outputEvents / outputEventsOnFalse.
const pendingActionAttachBranch = ref<null | 'true' | 'false'>(null)
const pendingActionAttachUuidsBefore = ref<string[]>([])

function openCreateActionFromRule (branch: 'true' | 'false') {
    pendingActionAttachBranch.value = branch
    pendingActionAttachUuidsBefore.value = globalOutputEvents.value
        .map((e: any) => e.uuid)
        .filter((u: any) => !!u)
    resetGlobalOutputEvent()
    loadEnvironmentTypesForOutputEvents()
    showCreateGlobalOutputEventModal.value = true
}

async function addGlobalOutputEvent () {
    // The four lock fields are only meaningful on a LOCK action, and the draft carries defaults
    // for them the whole time a form is open. Sending them regardless would persist a scope, a
    // level and a requirement on every rejection and notification -- noise in the stored JSONB
    // that reads like configuration. The backend drops them too; this keeps the payload honest.
    if (globalOutputEvent.value.type !== 'LOCK') {
        globalOutputEvent.value.lockScope = undefined as any
        globalOutputEvent.value.lockUnlockLevel = undefined as any
        globalOutputEvent.value.lockAttestationRequirement = undefined as any
        globalOutputEvent.value.lockReason = undefined as any
    }

    const eventToPush = commonFunctions.deepCopy(globalOutputEvent.value)
    if (eventToPush.type === 'VDR_SNAPSHOT_ARTIFACT') {
        if (globalSnapshotMode.value === 'NONE') {
            eventToPush.snapshotApprovalEntry = null
            eventToPush.snapshotLifecycle = null
        } else if (globalSnapshotMode.value === 'APPROVAL') {
            eventToPush.snapshotLifecycle = null
        } else if (globalSnapshotMode.value === 'LIFECYCLE') {
            eventToPush.snapshotApprovalEntry = null
        }
        eventToPush.approvedEnvironment = null
    } else if (eventToPush.type === 'ADD_APPROVED_ENVIRONMENT') {
        eventToPush.snapshotApprovalEntry = null
        eventToPush.snapshotLifecycle = null
    } else {
        eventToPush.snapshotApprovalEntry = null
        eventToPush.snapshotLifecycle = null
        eventToPush.approvedEnvironment = null
    }
    const validation = validateOutputTrigger(eventToPush)
    if (!validation.valid) {
        notify('error', 'Validation Error', validation.error!)
        return
    }
    // TEA-13: the public warning when a new policy-wide TEA_PUBLISH is configured (a new entry, or
    // one whose stored type was not TEA_PUBLISH; design 3.5). Reads fresh and fails closed: nothing
    // is pushed or saved on a failed read or a cancel, and the modal stays open.
    const storedType = eventToPush.uuid ? globalOutputEvents.value.find((e: any) => e.uuid === eventToPush.uuid)?.type : null
    if (eventToPush.type === 'TEA_PUBLISH' && storedType !== 'TEA_PUBLISH' && teaProfilesAvailable(myUser.value?.installationType)) {
        const read = await loadTeaOrgExposure()
        if (!read) {
            notify('error', 'Error', 'Could not read the TEA profiles of this organization; nothing was saved.')
            return
        }
        const c = teaConfirmBeforeGlobalAutoPublish(teaOrgPublicSources(read.view, read.rows), eventToPush.name)
        if (c) {
            const answer: any = await Swal.fire({ ...c, icon: 'warning', showCancelButton: true, cancelButtonText: 'Cancel' })
            if (!answer?.isConfirmed) return
        }
    }
    if (eventToPush.uuid) {
        const existingIndex = globalOutputEvents.value.findIndex((e: any) => e.uuid === eventToPush.uuid)
        if (existingIndex > -1) {
            globalOutputEvents.value[existingIndex] = eventToPush
        } else {
            globalOutputEvents.value.push(eventToPush)
        }
    } else {
        globalOutputEvents.value.push(eventToPush)
    }
    // Await save so we can read back the server-assigned uuid for any
    // newly-created entry. Then if this modal was opened from a rule's
    // "+ Create new action" button, attach the new uuid to the rule's
    // outputEvents / outputEventsOnFalse list.
    const branch = pendingActionAttachBranch.value
    const beforeUuids = new Set(pendingActionAttachUuidsBefore.value)
    pendingActionAttachBranch.value = null
    pendingActionAttachUuidsBefore.value = []
    saveGlobalOutputEvents().then(() => {
        if (branch) {
            const newOne = globalOutputEvents.value.find((e: any) => e.uuid && !beforeUuids.has(e.uuid))
            if (newOne && newOne.uuid) {
                const target = branch === 'true' ? 'outputEvents' : 'outputEventsOnFalse'
                const list: string[] = globalInputEvent.value[target] || []
                if (!list.includes(newOne.uuid)) {
                    globalInputEvent.value[target] = [...list, newOne.uuid]
                }
            }
        }
    })
    resetGlobalOutputEvent()
    showCreateGlobalOutputEventModal.value = false
}

function editGlobalOutputEvent (event: any) {
    globalOutputEvent.value = commonFunctions.deepCopy(event)
    // Show the defaults actually in force rather than an empty radio group that looks like a
    // choice nobody made; the backend applies the same ones when these arrive null.
    if (!globalOutputEvent.value.lockScope) globalOutputEvent.value.lockScope = 'BRANCH'
    if (!globalOutputEvent.value.lockUnlockLevel) globalOutputEvent.value.lockUnlockLevel = 'HUMAN'
    if (!globalOutputEvent.value.lockAttestationRequirement) globalOutputEvent.value.lockAttestationRequirement = 'ANY'
    if (!globalOutputEvent.value.lockReason) globalOutputEvent.value.lockReason = ''
    if (globalOutputEvent.value.snapshotApprovalEntry) {
        globalSnapshotMode.value = 'APPROVAL'
    } else if (globalOutputEvent.value.snapshotLifecycle) {
        globalSnapshotMode.value = 'LIFECYCLE'
    } else {
        globalSnapshotMode.value = 'NONE'
    }
    loadEnvironmentTypesForOutputEvents()
    showCreateGlobalOutputEventModal.value = true
}

async function loadEnvironmentTypesForOutputEvents () {
    if (environmentTypes.value.length > 0) return
    const resp = await graphqlClient.query({
        query: graphqlQueries.EnvironmentTypesGql,
        variables: { orgUuid: orgResolved.value }
    })
    environmentTypes.value = resp.data.environmentTypes || []
}

// Caller (table render) has already confirmed via n-popconfirm.
async function deleteGlobalOutputEvent (uuid: string, name?: string) {
    // Reference check still happens here so the inline popconfirm
    // can't bypass it. If found, the row goes nowhere and we emit the
    // refusal toast (same as before).
    const referencedBy = globalInputEvents.value.find((ie: any) => ie.outputEvents && ie.outputEvents.includes(uuid))
    if (referencedBy) {
        notify('error', 'Error', 'Cannot delete: this action is referenced by a policy-wide rule.')
        return
    }
    const idx = globalOutputEvents.value.findIndex((e: any) => e.uuid === uuid)
    if (idx > -1) {
        globalOutputEvents.value.splice(idx, 1)
        saveGlobalOutputEvents()
        notify('success', 'Deleted', 'Policy-wide action deleted.')
    }
}

// Quick-toggle helper bound to the per-row switch in the Policy-Wide
// Rules table — flips the flag and writes the whole list back in one go
// so the on-row toggle behaves the same as opening the modal and
// saving.
function toggleGlobalInputEventEnabled (row: any, val: boolean) {
    const idx = globalInputEvents.value.findIndex((e: any) => e.uuid === row.uuid)
    if (idx < 0) return
    globalInputEvents.value[idx] = { ...globalInputEvents.value[idx], enabled: val }
    saveGlobalInputEvents()
}

function addGlobalInputEvent () {
    const eventToPush = commonFunctions.deepCopy(globalInputEvent.value)
    const validation = validateInputTrigger(eventToPush)
    if (!validation.valid) {
        if (validation.field === 'celExpression') {
            globalCelExpressionError.value = validation.error
        } else {
            notify('error', 'Validation Error', validation.error!)
        }
        return
    }
    globalCelExpressionError.value = ''
    if (eventToPush.uuid) {
        const existingIndex = globalInputEvents.value.findIndex((e: any) => e.uuid === eventToPush.uuid)
        if (existingIndex > -1) {
            globalInputEvents.value[existingIndex] = eventToPush
        } else {
            globalInputEvents.value.push(eventToPush)
        }
    } else {
        globalInputEvents.value.push(eventToPush)
    }
    saveGlobalInputEvents()
    resetGlobalInputEvent()
    showCreateGlobalInputEventModal.value = false
}

function editGlobalInputEvent (event: any) {
    globalInputEvent.value = commonFunctions.deepCopy(event)
    globalCelExpressionError.value = ''
    showCreateGlobalInputEventModal.value = true
}

// Caller has already confirmed via n-popconfirm.
async function deleteGlobalInputEvent (uuid: string, _name?: string) {
    const idx = globalInputEvents.value.findIndex((e: any) => e.uuid === uuid)
    if (idx > -1) {
        globalInputEvents.value.splice(idx, 1)
        saveGlobalInputEvents()
        notify('success', 'Deleted', 'Policy-wide rule deleted.')
    }
}

const globalOutputEventTableFields: DataTableColumns<any> = [
    {
        key: 'name',
        title: 'Name'
    },
    {
        key: 'type',
        title: 'Type',
        render: (row: any) => {
            const label = outputEventTypeLabel(outputTriggerTypeOptions, row.type)
            const title = row.type === 'TEA_PUBLISH' ? teaOrgPublicBadgeTitle(teaOrgSources.value) : null
            if (!title) return label
            return h('span', [label, ' ', h(NTag, { size: 'small', type: 'error', bordered: false, title, 'data-testid': 'tea-public-badge' }, () => 'PUBLIC')])
        }
    },
    {
        key: 'toReleaseLifecycle',
        title: 'Lifecycle',
        render: (row: any) => {
            const option = outputTriggerLifecycleOptions.find(opt => opt.value === row.toReleaseLifecycle)
            return option ? option.label : (row.toReleaseLifecycle || '')
        }
    },
    {
        key: 'actions',
        title: 'Actions',
        minWidth: 50,
        render: (row: any) => {
            let els: any[] = []
            if (isWritable.value) {
                const editEl = h(NIcon, {
                    title: 'Edit Action',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => editGlobalOutputEvent(row)
                }, () => h(EditIcon))
                const deleteEl = h(NPopconfirm, {
                    onPositiveClick: () => deleteGlobalOutputEvent(row.uuid, row.name)
                }, {
                    trigger: () => h(NIcon, {
                        title: 'Delete Action',
                        class: 'icons clickable',
                        size: 20
                    }, () => h(Trash)),
                    default: () => `Delete policy-wide action "${row.name}"?`
                })
                els.push(editEl, deleteEl)
            }
            if (!els.length) els = [h('div', 'N/A')]
            return els
        }
    }
]

const globalInputEventTableFields: DataTableColumns<any> = [
    {
        key: 'enabled',
        title: 'Enabled',
        width: 90,
        render: (row: any) => {
            // Default true when field absent (older stored events).
            const checked = row.enabled !== false
            return h(NSwitch, {
                value: checked,
                disabled: !isWritable.value,
                'onUpdate:value': (v: boolean) => toggleGlobalInputEventEnabled(row, v)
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
            // Show precondition first when present so the gate is
            // visible at a glance — same display priority as the main
            // CEL since it can block the rule from firing entirely.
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
                els.push(h(NAlert, { type: 'warning', style: 'font-size: 12px; margin-top: 4px;' }, { default: () => 'No CEL expression — rule will not fire. Edit to add a condition.' }))
            }
            return h('div', els)
        }
    },
    {
        key: 'outputTriggers',
        title: 'Policy Actions',
        minWidth: 153,
        render: (row: any) => {
            const nameOf = (uuids: string[]): string => (uuids || []).map((u: string) => {
                const oe = globalOutputEvents.value.find((x: any) => x.uuid === u)
                return oe ? oe.name : ''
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
        minWidth: 75,
        render: (row: any) => {
            let els: any[] = []
            if (isWritable.value) {
                const editEl = h(NIcon, {
                    title: 'Edit Rule',
                    class: 'icons clickable',
                    size: 20,
                    onClick: () => editGlobalInputEvent(row)
                }, () => h(EditIcon))
                const deleteEl = h(NPopconfirm, {
                    onPositiveClick: () => deleteGlobalInputEvent(row.uuid, row.name)
                }, {
                    trigger: () => h(NIcon, {
                        title: 'Delete Rule',
                        class: 'icons clickable',
                        size: 20
                    }, () => h(Trash)),
                    default: () => `Delete policy-wide rule "${row.name}"?`
                })
                els.push(editEl, deleteEl)
            }
            if (!els.length) els = [h('div', 'N/A')]
            return els
        }
    }
]

const globalEventsPagination = reactive({ pageSize: 5 })

</script>
  
<style scoped lang="scss">
.approvalRow:hover {
    background-color: #d9eef3;
}

.approvalTypeHeader {
    writing-mode: vertical-lr;
    
}
.approvalTypeCB {
    width: 24px;
    display: block;
}

.approvalMatrixContainer {
    max-width: 50%;
}

.removeFloat {
    clear: both;
}

.inviteUserForm {
    margin-bottom: 10px;
}

.createUserGroupForm {
    margin-bottom: 10px;
}

:deep(.inactive-row td) {
    opacity: 0.55;
    background-color: #f5f5f5 !important;
}

:deep(.selected-policy-row td) {
    background-color: #d9eef3 !important;
    font-weight: bold;
}
</style>
  