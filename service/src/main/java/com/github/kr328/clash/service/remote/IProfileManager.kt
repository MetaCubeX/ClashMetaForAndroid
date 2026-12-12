package com.github.kr328.clash.service.remote

import com.github.kr328.clash.core.model.Rule
import com.github.kr328.clash.core.model.RuleList
import com.github.kr328.clash.core.model.RuleMatch
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.kaidl.BinderInterface
import java.util.*

@BinderInterface
interface IProfileManager {
    suspend fun create(type: Profile.Type, name: String, source: String = "", ageSecretKey: String? = null): UUID
    suspend fun clone(uuid: UUID): UUID
    suspend fun commit(uuid: UUID, callback: IFetchObserver? = null)
    suspend fun release(uuid: UUID)
    suspend fun delete(uuid: UUID)
    suspend fun patch(uuid: UUID, name: String, source: String, interval: Long, ageSecretKey: String?)
    suspend fun update(uuid: UUID)
    suspend fun queryByUUID(uuid: UUID): Profile?
    suspend fun queryAll(): List<Profile>
    suspend fun queryActive(): Profile?
    suspend fun setActive(profile: Profile)

    /**
     * Rules of an imported profile, see [Rule.Scope]. With [effective], rules
     * and sub-rules include the changes of the app settings applied when
     * loading, e.g. the landing proxy.
     *
     * @return null when the rule provider has not been downloaded yet.
     */
    suspend fun queryRules(uuid: UUID, scope: Rule.Scope, name: String, effective: Boolean): RuleList?

    /**
     * The rule of [queryRules] that a connection to [target], a domain or IP,
     * would match. Only for [Rule.Scope.Rules] and [Rule.Scope.SubRules].
     *
     * @return null when [target] is neither a domain nor an IP.
     */
    suspend fun matchRules(
        uuid: UUID,
        scope: Rule.Scope,
        name: String,
        effective: Boolean,
        target: String,
    ): RuleMatch?
}
