package com.dotori.guide.session;

import org.springframework.data.jpa.repository.JpaRepository;

interface GuideSessionRepository extends JpaRepository<GuideSession, String> {
}
