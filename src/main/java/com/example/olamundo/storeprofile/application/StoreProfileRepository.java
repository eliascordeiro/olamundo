package com.example.olamundo.storeprofile.application;

import java.util.Optional;
import java.util.UUID;

import com.example.olamundo.storeprofile.domain.StoreProfile;

public interface StoreProfileRepository {
	Optional<StoreProfile> find(UUID storeId);

	void save(StoreProfile profile, String actorId);
}
