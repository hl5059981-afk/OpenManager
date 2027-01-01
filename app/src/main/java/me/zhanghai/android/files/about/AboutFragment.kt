/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import me.zhanghai.android.files.databinding.AboutFragmentBinding
import me.zhanghai.android.files.ui.LicensesDialogFragment
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.startActivitySafe

class AboutFragment : Fragment() {
    private lateinit var binding: AboutFragmentBinding

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        AboutFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        val activity = requireActivity() as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar!!.setDisplayHomeAsUpEnabled(true)

        // This fork hides upstream promotion, author contact, donation, and social-channel surfaces.
        binding.telegramLayout.visibility = View.GONE
        binding.cardAuthor.visibility = View.GONE
        binding.cardDonate.visibility = View.GONE

        // Project information and licenses.
        binding.gitHubLayout.setOnClickListener { startActivitySafe(GITHUB_URI.createViewIntent()) }
        binding.licensesLayout.setOnClickListener { LicensesDialogFragment.show(this) }
        binding.privacyPolicyLayout.setOnClickListener {
            startActivitySafe(PRIVACY_POLICY_URI.createViewIntent())
        }

        // Material Files, the project OpenManager started from: one line at the bottom.
        binding.baseProjectNote.setOnClickListener {
            startActivitySafe(BASE_PROJECT_GITHUB_URI.createViewIntent())
        }

    }

    companion object {
        private val GITHUB_URI by lazy { Uri.parse("https://github.com/hl5059981-afk/OpenManager") }
        private val PRIVACY_POLICY_URI by lazy {
            Uri.parse("https://github.com/hl5059981-afk/OpenManager/blob/mod/PRIVACY.md")
        }
        private val BASE_PROJECT_GITHUB_URI by lazy {
            Uri.parse("https://github.com/zhanghai/MaterialFiles")
        }
    }
}
