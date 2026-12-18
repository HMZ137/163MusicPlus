package com.qinghe.music163pro.fragment;

import android.content.Intent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.qinghe.music163pro.R;
import com.qinghe.music163pro.activity.UserProfileActivity;
import com.qinghe.music163pro.api.MusicApiHelper;
import com.qinghe.music163pro.model.UserInfo;
import com.qinghe.music163pro.util.NetworkImageLoader;

import java.util.List;

/**
 * 搜索结果里的「用户」页（第 4 个结果类型，2026-12-19）。
 * 数据来自 /api/cloudsearch/pc type=1002；点击进入 {@link UserProfileActivity}。
 */
public class SearchUsersFragment extends SearchListFragment<UserInfo> {

    @Override
    protected int pageIndex() {
        return 3;
    }

    @Override
    protected CharSequence pageName() {
        return "用户";
    }

    @Override
    protected int itemLayoutRes() {
        return R.layout.item_user;
    }

    @Override
    protected int itemTextRes() {
        return R.id.tv_user_name;
    }

    @Override
    protected void bindRow(View row, UserInfo user) {
        TextView tvName = row.findViewById(R.id.tv_user_name);
        TextView tvInfo = row.findViewById(R.id.tv_user_info);
        ImageView ivAvatar = row.findViewById(R.id.iv_user_avatar);
        tvName.setText(user.getNickname() == null ? "" : user.getNickname());
        String sig = user.getSignature();
        tvInfo.setText(sig == null || sig.trim().isEmpty() ? "暂无签名" : sig.trim());
        if (ivAvatar != null) {
            NetworkImageLoader.load(ivAvatar, user.getAvatarUrl());
        }
    }

    @Override
    protected String coverUrl(UserInfo user) {
        return user.getAvatarUrl();
    }

    @Override
    protected void fetchPage(int offset, PageCallback<UserInfo> callback) {
        MusicApiHelper.searchUsers(keyword(), offset, cookie(),
                new MusicApiHelper.SearchUserCallback() {
                    @Override
                    public void onResult(List<UserInfo> users) {
                        callback.onResult(users);
                    }

                    @Override
                    public void onError(String message) {
                        callback.onError(message);
                    }
                });
    }

    @Override
    protected void onItemClicked(int position, UserInfo user) {
        Intent intent = new Intent(requireContext(), UserProfileActivity.class);
        intent.putExtra("user_id", user.getUserId());
        intent.putExtra("nickname", user.getNickname());
        intent.putExtra("avatar_url", user.getAvatarUrl());
        startActivity(intent);
    }

    @Override
    protected void onEmptyFirstPage() {
        com.qinghe.music163pro.util.UiKit.toast(requireContext(), "没有找到相关用户");
    }
}
