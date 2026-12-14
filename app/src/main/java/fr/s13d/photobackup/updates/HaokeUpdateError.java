/*
 * Copyright (C) 2026 Haoke Community Optimization
 * Licensed under the Apache License, Version 2.0
 */

package fr.s13d.photobackup.updates;

public final class HaokeUpdateError extends RuntimeException
{
    public final String code;

    public HaokeUpdateError(String code)
    {
        super(code);
        this.code = code;
    }

    public HaokeUpdateError(String code, String message)
    {
        super(message);
        this.code = code;
    }
}
