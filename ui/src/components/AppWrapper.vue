<template>
    <div class="app-wrapper">
        <n-config-provider>
            <n-loading-bar-provider><n-notification-provider placement="bottom-right"><n-message-provider><n-dialog-provider>
                <div class="main-content" v-if="!showSignUpFlow">
                    <div class="content-area">
                        <n-layout>
                            <n-layout-content >
                                <top-nav-bar />
                            </n-layout-content>
                        </n-layout>
                        <license-over-limit-banner v-if="myUser && myUser.uuid" />
                        <no-org-permission-banner v-if="myUser && myUser.uuid" />
                        <dtrack-unassigned-banner v-if="myUser && myUser.uuid" />
                        <n-layout>
                            <n-layout-content >
                                <left-nav-bar />
                            </n-layout-content>
                        </n-layout>
                    </div>
                    <app-footer />
                </div>
                <sign-up-flow v-if="showSignUpFlow === 'signup'" />
                <verify-email v-if="showSignUpFlow === 'verifyEmail'" />
                <join-organization v-if="showSignUpFlow === 'joinOrganization'" />
            </n-dialog-provider></n-message-provider></n-notification-provider></n-loading-bar-provider>
        </n-config-provider>
    </div>
</template>
<script lang="ts">
export default {
    name: 'AppWrapper'
}
</script>
<script lang="ts" setup>
import { ref, ComputedRef, computed } from 'vue'
import { NConfigProvider, NLayout, NSpace, NLayoutContent, NNotificationProvider, NLoadingBarProvider, NMessageProvider, NDialogProvider } from 'naive-ui'
import TopNavBar from './TopNavBar.vue'
import LeftNavBar from './LeftNavBar.vue'
import AppFooter from './AppFooter.vue'
import LicenseOverLimitBanner from './LicenseOverLimitBanner.vue'
import NoOrgPermissionBanner from './NoOrgPermissionBanner.vue'
import DtrackUnassignedBanner from './DtrackUnassignedBanner.vue'
import { useStore } from 'vuex'
import constants from '@/utils/constants'
import SignUpFlow from '@/components/SignUpFlow.vue'
import VerifyEmail from '@/components/VerifyEmail.vue'
import JoinOrganization from '@/components/JoinOrganization.vue'
import { fetchWithAuth } from '../utils/fetchClient'
import Swal from 'sweetalert2'
import gql from 'graphql-tag'
import graphqlClient from '../utils/graphql'
import commonFunctions from '../utils/commonFunctions'
import { loadBranding, supportContactHtml } from '../utils/branding'
import { escapeHtml } from '../utils/escapeHtml'


const store = useStore()
// The branding is awaited so the first paint is already branded; loadBranding is bounded and never throws.
await Promise.all([loadBranding(), fetchCsrfToken()])
const fetchUserResult = await store.dispatch('fetchMyUser')
if (!fetchUserResult || fetchUserResult._seatRefused || fetchUserResult._unauthorized || fetchUserResult._offline) {
    console.log(fetchUserResult)
    store.commit('SET_FETCH_USER_STATUS', fetchUserResult || { _offline: true, _errorMessage: 'No response' })
    await commonFunctions.handleFetchUserResult(fetchUserResult)
}
const myUser: ComputedRef<any> = computed((): any => store.getters.myuser)

const showSignUpFlow = ref('')
async function fetchCsrfToken() {
    // Check if XSRF-TOKEN cookie already exists
    const existingToken = document.cookie
        .split('; ')
        .find(row => row.startsWith('XSRF-TOKEN='))
        ?.split('=')[1];
    
    if (existingToken) {
        // Cookie already present, skip the call
        return;
    }
    
    // Call endpoint to trigger XSRF-TOKEN cookie being set by backend
    // The cookie will be automatically read by Axios and Apollo Client
    await fetchWithAuth('/api/manual/v1/fetchCsrf');
}

const onCreate = async function () {
    if (window.location.href.includes('/verifyEmail/')) {
        showSignUpFlow.value = 'verifyEmail'
    } else if (window.location.href.includes('/joinOrganization/')) {
        showSignUpFlow.value = 'joinOrganization'
    } else if (!myUser.value.policiesAccepted || !myUser.value.email.length || 
        !myUser.value.allEmails.find((a: any) => a.email === myUser.value.email && a.isVerified) ||
        !myUser.value.organizations.length) {
        showSignUpFlow.value = 'signup'
    } else {
        // resolve redirect if any
        const requestedRedirect = window.localStorage.getItem(constants.RelizaRedirectLocalStorage)
        if (requestedRedirect) {
            console.log('redirecting to pre-authorized location')
            window.localStorage.removeItem(constants.RelizaRedirectLocalStorage)
            window.location.href = requestedRedirect
        }
        await store.dispatch('fetchMyOrganizations')
    }
    if(myUser.value.systemSealed && !showSignUpFlow.value){
        Swal.fire({
            title: 'Submit your installation secret to unseal the system',
            input: 'text',
            inputAttributes: {
                autocapitalize: 'off'
            },
            showCancelButton: false,
            confirmButtonText: 'UnSeal',
            showLoaderOnConfirm: true,
            preConfirm: async (secret) => {
                try{
                    await graphqlClient.mutate({
                        mutation: gql`
                            mutation unSealSystem($secret: String) {
                                unSealSystem(secret: $secret)
                            }`,
                        variables: {secret: secret},
                        fetchPolicy: 'no-cache'
                    })
                }   catch (err: any) {
                    Swal.showValidationMessage(escapeHtml(
                        `Failed!: ${commonFunctions.parseGraphQLError(err.message)}`
                    ))
                }
            },
            allowOutsideClick: () => false
        }).then(async(result) => {
            if (result.isConfirmed) {
                
                Swal.fire({ titleText: "Success!", text: "System Unsealed Successfully", icon: "success" }).then(() => {
                    window.location.href = '/'
                })
            
            }
        })
    }
    
    // Check license validity
    if (!myUser.value.systemSealed && !myUser.value.isLicenseValid && !showSignUpFlow.value && myUser.value.installationType !== 'OSS') {
        if (myUser.value.isGlobalAdmin) {
            // Global admin: show upload license modal
            Swal.fire({
                title: 'License Invalid or Expired',
                html: '<p>The software license is not valid. Please upload a new license to continue.</p><textarea id="license-input" placeholder="Paste license string here" rows="6" style="width: 100%; font-family: monospace;"></textarea>',
                showCancelButton: false,
                confirmButtonText: 'Upload License',
                showLoaderOnConfirm: true,
                allowOutsideClick: () => false,
                allowEscapeKey: false,
                scrollbarPadding: false,
                preConfirm: async () => {
                    const licenseInput = document.getElementById('license-input') as HTMLTextAreaElement
                    const licenseString = licenseInput?.value
                    if (!licenseString || !licenseString.trim()) {
                        Swal.showValidationMessage('Please enter a license string')
                        return false
                    }
                    try {
                        await graphqlClient.mutate({
                            mutation: gql`
                                mutation uploadLicense($license: String!) {
                                    uploadLicense(license: $license) {
                                        baseUri
                                        validFrom
                                        validTo
                                        maxWriteUsers
                                        maxReadUsers
                                    }
                                }`,
                            variables: { license: licenseString },
                            fetchPolicy: 'no-cache'
                        })
                    } catch (err: any) {
                        Swal.showValidationMessage(escapeHtml(
                            `Failed: ${commonFunctions.parseGraphQLError(err.message)}`
                        ))
                        return false
                    }
                }
            }).then(async (result) => {
                if (result.isConfirmed) {
                    Swal.fire({ titleText: 'Success!', text: 'License uploaded successfully', icon: 'success' }).then(() => {
                        window.location.href = '/'
                    })
                }
            })
        } else {
            // Non-admin: show contact admin message
            Swal.fire({
                title: 'License Invalid or Expired',
                // eslint-disable-next-line no-restricted-syntax -- constants, and the branding contact through supportContactHtml, which escapes it
                html: `<p>The software license is not valid.</p><p>Please contact your Global System Administrator or ${supportContactHtml()}</p>`,
                icon: 'warning',
                showCancelButton: false,
                showConfirmButton: false,
                allowOutsideClick: () => false,
                allowEscapeKey: false
            })
        }
    }
}

await onCreate()

</script>

<!-- Add "scoped" attribute to limit CSS to this component only -->
<style scoped lang="scss">
.app-wrapper {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
}

.main-content {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
}

.content-area {
  flex: 1;
}
</style>
