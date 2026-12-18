package com.qinghe.music163pro.model;

/**
 * 搜索结果里的用户（/api/cloudsearch/pc type=1002 → result.userprofiles 的单项）。
 * 用于「用户」结果页与用户主页入口。
 */
public class UserInfo {

    private long userId;
    private String nickname = "";
    private String avatarUrl = "";
    private String signature = "";
    private boolean followed;

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public String getSignature() {
        return signature;
    }

    public void setSignature(String signature) {
        this.signature = signature;
    }

    public boolean isFollowed() {
        return followed;
    }

    public void setFollowed(boolean followed) {
        this.followed = followed;
    }
}
