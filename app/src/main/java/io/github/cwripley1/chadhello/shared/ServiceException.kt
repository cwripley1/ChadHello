package io.github.cwripley1.chadhello.shared

/** A problem that would hit every photo, such as a bad key, with a message to show. Never contains the key. */
class ServiceException(message: String) : Exception(message)
