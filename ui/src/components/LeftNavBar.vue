<template>
    <div>
        <n-space id="vertNav" vertical>
            <n-layout has-sider>
                <n-layout-sider
                    bordered
                    collapse-mode="width"
                    :collapsed-width="64"
                    :width="240"
                    :collapsed="collapsed"
                    @collapse="collapsed = true"
                    @expand="collapsed = false"
                >
                    <n-menu
            v-model:value="activeKey"
            :collapsed="collapsed"
            :collapsed-width="64"
            :collapsed-icon-size="22"
            :options="computedMenuOptions"
            default-value="home"
            />
                </n-layout-sider>
                <n-layout>
                    <!-- Route components use top-level await (async setup), so each
                         navigation must suspend at its own boundary. Without this
                         nested Suspense, the keyed remount re-suspends the app-root
                         Suspense, and a patch landing mid-resolution (menu active
                         item, store updates) intermittently leaves both the old and
                         new route subtrees stacked in the DOM until a full reload.
                         RouteComponent is renamed from the slot's Component prop
                         because a bare `Component` here is the exact hazard that
                         broke `npm run dev`: the SFC compiler collects identifiers
                         out of directive expressions, and any that matches a script
                         import is emitted into __returned__ as a VALUE. That defeats
                         esbuild's elision of vue's type-only `Component` export, and
                         the browser then rejects the module for a named export the
                         optimized dep does not have. Keep the rename.

                         Keyed by $route.path, NOT fullPath: query params carry
                         UI state (sub-tabs, filters, deep-link modals), and a
                         fullPath key forced a full view teardown + refetch on
                         every query-only navigation — e.g. the Integrations
                         active-count visibly re-counting on each sub-tab
                         switch. Views that sync state to the query react to
                         query changes with watchers instead. -->
                    <router-view v-slot="{ Component: RouteComponent }">
                        <template v-if="RouteComponent">
                            <Suspense>
                                <component
                                    :is="RouteComponent"
                                    style="margin-left: 5px; margin-right: 5px;"
                                    class="nofloat viewWrapper"
                                    @routerViewEvent="routerViewEventHandle"
                                    :key="$route.path"
                                />
                            </Suspense>
                        </template>
                    </router-view>
                </n-layout>
            </n-layout>
        </n-space>
    </div>
</template>

<script lang="ts">
export default {
    name: 'LeftNavBar'
}
</script>
<script lang="ts" setup>
import { NSpace, NLayout, NLayoutSider, NMenu, NIcon } from 'naive-ui'
import type { MenuOption } from 'naive-ui'
import { ref, h, ComputedRef, computed, Ref, watch } from 'vue'
import type { Component } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { navKeyOf } from '@/utils/leftNavKey'
import { useStore } from 'vuex'
import { HomeOutlined as HomeIcon, CloudServerOutlined, BugOutlined } from '@vicons/antd'
import { Adjustments, Folder, Stack2, BrandGit, Key, ChartBar, GitPullRequest, Robot, Truck, FileCertificate } from '@vicons/tabler'
import { useFdaPremarketSwitch } from '@/utils/fdaPremarketSwitch'
import { CloudDownload } from '@vicons/tabler'


function renderIcon (icon: Component) {
    return () => h(NIcon, null, { default: () => h(icon) })
}


const menuOptions = function (org : string, myuser: any, fdaOffered = false) : MenuOption[] {
    const baseOptions =  [
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'home',
                            params: {}
                        }
                    },
                    { default: () => 'Home' }
                ),
            key: 'home',
            icon: renderIcon(HomeIcon)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'ComponentsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Components' }
                ),
            key: 'components',
            icon: renderIcon(Folder)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'ProductsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Products' }
                ),
            key: 'products',
            icon: renderIcon(Stack2)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'AiAgentsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'AI Agents' }
                ),
            key: 'aiAgents',
            icon: renderIcon(Robot)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'VcsReposOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'VCS' }
                ),
            key: 'vcsRepos',
            icon: renderIcon(BrandGit)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'PullRequestsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Pull Requests' }
                ),
            key: 'pullRequests',
            icon: renderIcon(GitPullRequest)
        },

    ]

    const nonOssOptions = [
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'InstancesOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Instances' }
                ),
            key: 'instances',
            icon: renderIcon(CloudServerOutlined)
        },
        // Distribution module: every non-OSS installation.
        ...(myuser.installationType !== 'OSS' ? [{
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'DistributionOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Distribution' }
                ),
            key: 'distribution',
            icon: renderIcon(Truck)
        }] : []),
        // FDAW-24 3.5: the organization's Submissions list, while FDA premarket is offered to the organization (F-7)
        ...(fdaOffered ? [{
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'SubmissionsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Submissions' }
                ),
            key: 'submissions',
            icon: renderIcon(FileCertificate)
        }] : []),
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'SecretsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Secrets' }
                ),
            key: 'secrets',
            icon: renderIcon(Key)
        },
        // Upstream sources (ReARM Pro): follows and one-offs of the organization.
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'UpstreamOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Upstream' }
                ),
            key: 'upstream',
            icon: renderIcon(CloudDownload)
        },
    ]

    const settingsOptions = [
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'AnalyticsOfOrg',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Statistics' }
                ),
            key: 'analytics',
            icon: renderIcon(ChartBar)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'VulnerabilityAnalysis',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Finding Analysis' }
                ),
            key: 'vulnerabilityAnalysis',
            icon: renderIcon(BugOutlined)
        },
        {
            label: () =>
                h(
                    RouterLink,
                    {
                        to: {
                            name: 'OrgSettings',
                            params: {orguuid: org}
                        }
                    },
                    { default: () => 'Organization Settings' }
                ),
            key: 'orgsettings',
            icon: renderIcon(Adjustments)
        },
    ]

    const topOptions = myuser.installationType !== 'OSS' ? baseOptions.concat(nonOssOptions) : baseOptions
    return topOptions.concat(settingsOptions)
}


const store = useStore()
const myorg: ComputedRef<any> = computed((): any => store.getters.myorg)

const isShowSecrets : boolean = false
const myUser : any = store.getters.myuser
const routerViewEventHandle = function (event : any) {
    console.log(event)
}

// FDAW-24 3.5 (F-7): the switch of the organization the nav shows, read again when the organization changes.
const fdaSwitch = useFdaPremarketSwitch(computed(() => myorg.value?.uuid), myUser?.installationType).fdaSwitch
const computedMenuOptions : ComputedRef<MenuOption[]> = computed((): MenuOption[] => menuOptions(myorg.value.uuid, myUser,
    fdaSwitch.value.offered))
const activeKey: Ref<string> =  ref<string>('home')
const collapsed: Ref<boolean> =  ref(true)

// The entry a route lights: its meta.nav (every AI Agents page), else its name's (RD2-19).
const route = useRoute()
watch(() => [route.name, route.meta], () => {
    const menuKey = navKeyOf(route.name, route.meta as Record<string, unknown>)
    if (menuKey) activeKey.value = menuKey
}, { immediate: true })


</script>

<!-- Add "scoped" attribute to limit CSS to this component only -->
<style scoped lang="scss">

</style>