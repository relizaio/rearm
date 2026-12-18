<template>
    <div class="submissions-of-org">
        <h4>Submissions</h4>
        <p v-if="!pro" data-testid="org-submissions-pro-only" class="text-muted">{{ ORG_SUBMISSIONS_PRO_ONLY }}</p>
        <template v-else>
            <div v-if="loadError" class="text-danger" data-testid="org-submissions-error">
                <span>{{ loadError }}</span>
                <n-button size="tiny" style="margin-left: 8px;" data-testid="org-submissions-retry" @click="read">Retry</n-button>
            </div>
            <p v-else-if="loaded && !total" data-testid="org-submissions-empty" class="text-muted">{{ ORG_SUBMISSIONS_EMPTY }}</p>
            <n-data-table v-if="!loadError && rows.length" data-testid="org-submissions" :columns="columns" :data="rows"
                :row-key="rowKey" :pagination="false" :bordered="false" size="small" :loading="loading" />
            <n-pagination v-if="!loadError && total > ORG_SUBMISSIONS_PAGE_SIZE" data-testid="org-submissions-pagination"
                class="org-submissions-pagination" :page="page" :page-size="ORG_SUBMISSIONS_PAGE_SIZE" :item-count="total"
                @update:page="goToPage" />
        </template>
    </div>
</template>

<script setup lang="ts">
// FDAW-24 3.5: the organization's Submissions list (Pro): every package of a release the caller may read, one row per
// release and kind (its head and/or open draft) and one per discarded draft, newest activity first; the server filters
// by component READ before paging (F-24). Every text is an interpolation or a text child, never raw HTML.
import { computed, h, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { useStore } from 'vuex'
import { NButton, NDataTable, NPagination } from 'naive-ui'
import graphqlClient from '@/utils/graphql'
import submissionQueries from '@/utils/submissionQueries'
import { graphqlRefusalText } from '@/utils/graphqlErrorText'
import { submissionsAvailable } from '@/utils/submissions'
import {
    ORG_SUBMISSIONS_EMPTY, ORG_SUBMISSIONS_PAGE_SIZE, ORG_SUBMISSIONS_PRO_ONLY, orgSubmissionRows, type OrgSubmissionRowView,
} from '@/utils/orgSubmissions'

const route = useRoute()
const store = useStore()
const myUser: any = store.getters.myuser
const orgUuid = computed(() => route.params.orguuid as string)
const pro = computed(() => submissionsAvailable(myUser?.installationType))

const page = ref(1)
const total = ref(0)
const served = ref<any[]>([])
const loaded = ref(false)
const loading = ref(false)
const loadError = ref<string | null>(null)
let seq = 0

const rows = computed(() => orgSubmissionRows(served.value, orgUuid.value))
const rowKey = (r: OrgSubmissionRowView) => r.key

const columns = [
    { key: 'product', title: 'Product', render: (r: OrgSubmissionRowView) => r.productLink
        ? h(RouterLink, { to: r.productLink, 'data-testid': 'org-submission-product-link' }, () => r.productText) : r.productText },
    { key: 'release', title: 'Release', render: (r: OrgSubmissionRowView) => h(RouterLink, { to: r.releaseLink,
        'data-testid': 'org-submission-release-link' }, () => r.releaseText) },
    { key: 'package', title: 'Package', render: (r: OrgSubmissionRowView) => r.packageText },
    { key: 'version', title: 'Version', render: (r: OrgSubmissionRowView) => r.versionText },
    { key: 'state', title: 'State', render: (r: OrgSubmissionRowView) => h('span', { 'data-testid': 'org-submission-state',
        style: 'white-space: pre-wrap;' }, r.stateText) },
    { key: 'sent', title: 'Sent', render: (r: OrgSubmissionRowView) => r.sentText },
    { key: 'fdaNumber', title: 'FDA number', render: (r: OrgSubmissionRowView) => r.fdaNumber },
    { key: 'lastActivity', title: 'Last activity', render: (r: OrgSubmissionRowView) => r.lastActivityText },
]

async function read () {
    if (!pro.value || !orgUuid.value) return
    const mine = ++seq
    loading.value = true
    loadError.value = null
    try {
        const resp: any = await graphqlClient.query({ query: submissionQueries.SubmissionsOfOrgGql, fetchPolicy: 'no-cache',
            variables: { org: orgUuid.value, limit: ORG_SUBMISSIONS_PAGE_SIZE, offset: (page.value - 1) * ORG_SUBMISSIONS_PAGE_SIZE } })
        if (mine !== seq) return
        served.value = resp?.data?.submissionsOfOrg?.rows ?? []
        total.value = resp?.data?.submissionsOfOrg?.total ?? 0
        loaded.value = true
    } catch (err: any) {
        if (mine !== seq) return
        console.error(err)
        served.value = []
        total.value = 0
        loadError.value = graphqlRefusalText(err)
    } finally {
        if (mine === seq) loading.value = false
    }
}

function goToPage (p: number) {
    page.value = p
    read()
}

watch(orgUuid, () => {
    page.value = 1
    read()
}, { immediate: true })
</script>

<style scoped>
.submissions-of-org {
    padding: 8px;
}
.org-submissions-pagination {
    margin-top: 8px;
}
</style>
